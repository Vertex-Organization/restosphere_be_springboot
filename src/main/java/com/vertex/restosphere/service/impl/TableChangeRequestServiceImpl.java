package com.vertex.restosphere.service.impl;

import static com.vertex.restosphere.common.util.Values.code;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.dto.request.TableChangeDecisionRequest;
import com.vertex.restosphere.dto.request.TableChangeRequest;
import com.vertex.restosphere.dto.response.TableChangeResponse;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.ApprovalRequestRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
@Transactional
public class TableChangeRequestServiceImpl implements TableChangeRequestService {
    private static final List<ApprovalRequest.Type> TYPES =
            List.of(ApprovalRequest.Type.TABLE_MERGE, ApprovalRequest.Type.TABLE_SPLIT);
    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final ApprovalRequestRepository requests;
    private final TableSessionService sessions;
    private final TableChangeRequestState requestState;
    private final WorkspaceStore db;
    private final WorkspaceCommit writes;
    private final ServiceWorkflow events;
    private final ObjectMapper json;

    private record MergePayload(UUID sourceSessionId) {}

    private record SplitPayload(UUID targetTableId, List<SplitItemRequest> items, int guestCount) {}

    @Override
    public TableChangeResponse create(UUID actorId, TableChangeRequest request) {
        Employee user = currentUser.require(actorId, Role.WAITER);
        restaurantLock.acquire();
        ApprovalRequest result = new ApprovalRequest();
        result.setTargetType("TABLE_SESSION");
        result.setTargetId(request.sessionId());
        result.setRequestedBy(user);
        if (request.type() == TableChangeRequest.Type.MERGE) {
            if (request.sourceSessionId() == null) {
                throw ApiException.badRequest("sourceSessionId", "Hãy chọn bàn nguồn để gộp.");
            }
            sessions.validateMerge(actorId, request.sessionId(), request.sourceSessionId());
            requestState.requireNoPending(
                    involvedSessions(request.sessionId(), request.sourceSessionId()));
            result.setType(ApprovalRequest.Type.TABLE_MERGE);
            result.setPayload(json.writeValueAsString(new MergePayload(request.sourceSessionId())));
        } else {
            if (request.targetTableId() == null
                    || request.guestCount() == null
                    || request.items() == null
                    || request.items().isEmpty()) {
                throw ApiException.badRequest("Hãy chọn bàn đích, món và số khách để tách.");
            }
            sessions.validateSplit(
                    actorId,
                    request.sessionId(),
                    request.targetTableId(),
                    request.items(),
                    request.guestCount());
            requestState.requireNoPending(involvedSessions(request.sessionId()));
            result.setType(ApprovalRequest.Type.TABLE_SPLIT);
            result.setPayload(
                    json.writeValueAsString(
                            new SplitPayload(
                                    request.targetTableId(),
                                    request.items(),
                                    request.guestCount())));
        }
        if (result.getPayload().length() > 4000) {
            throw ApiException.badRequest(
                    "items", "Yêu cầu có quá nhiều món, vui lòng chọn ít món hơn.");
        }
        result.setReason(
                request.reason() == null || request.reason().isBlank()
                        ? request.type() == TableChangeRequest.Type.MERGE
                                ? "Yêu cầu gộp bàn"
                                : "Yêu cầu tách bàn"
                        : request.reason().trim());
        requests.save(result);
        for (Role role : List.of(Role.CASHIER, Role.MANAGER)) {
            events.notify(
                    role,
                    "TABLE_CHANGE_REQUESTED",
                    result.getReason(),
                    result.getReason(),
                    result.getId().toString());
        }
        writes.commit(user, "request-table-change");
        return response(result);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TableChangeResponse> list(UUID actorId, ApprovalRequest.Status status) {
        Employee user = currentUser.require(actorId, Role.WAITER, Role.CASHIER, Role.MANAGER);
        return requests
                .findTableChanges(TYPES, status, user.getRole() == Role.WAITER ? actorId : null)
                .stream()
                .map(this::response)
                .toList();
    }

    @Override
    public TableChangeResponse decide(
            UUID actorId, UUID requestId, TableChangeDecisionRequest decision) {
        Employee user = currentUser.require(actorId, Role.CASHIER, Role.MANAGER);
        restaurantLock.acquire();
        ApprovalRequest request = pending(requestId);
        if (!decision.approve() && (decision.reason() == null || decision.reason().isBlank())) {
            throw ApiException.badRequest("reason", "Vui lòng nhập lý do từ chối.");
        }
        if (decision.approve()) {
            validate(request, actorId);
            request.setStatus(ApprovalRequest.Status.APPROVED);
            if (request.getType() == ApprovalRequest.Type.TABLE_MERGE) {
                var payload = json.readValue(request.getPayload(), MergePayload.class);
                sessions.merge(actorId, request.getTargetId(), payload.sourceSessionId());
            } else {
                var payload = json.readValue(request.getPayload(), SplitPayload.class);
                sessions.split(
                        actorId,
                        request.getTargetId(),
                        payload.targetTableId(),
                        payload.items(),
                        payload.guestCount());
            }
        } else {
            request.setStatus(ApprovalRequest.Status.REJECTED);
        }
        request.setDecidedBy(user);
        request.setDecidedAt(Instant.now());
        request.setDecisionNote(decision.reason() == null ? null : decision.reason().trim());
        Notification notification = new Notification();
        notification.setRecipient(request.getRequestedBy());
        notification.setKind("REQUEST_DECIDED");
        notification.setTitle(decision.approve() ? "Yêu cầu đã được duyệt" : "Yêu cầu bị từ chối");
        notification.setBody(
                decision.reason() == null || decision.reason().isBlank()
                        ? request.getReason()
                        : decision.reason().trim());
        notification.setPath(request.getId().toString());
        db.save(notification);
        writes.commit(user, "decide-table-change");
        return response(request);
    }

    private void validate(ApprovalRequest request, UUID actorId) {
        try {
            if (request.getType() == ApprovalRequest.Type.TABLE_MERGE) {
                var payload = json.readValue(request.getPayload(), MergePayload.class);
                sessions.validateMerge(actorId, request.getTargetId(), payload.sourceSessionId());
            } else {
                var payload = json.readValue(request.getPayload(), SplitPayload.class);
                sessions.validateSplit(
                        actorId,
                        request.getTargetId(),
                        payload.targetTableId(),
                        payload.items(),
                        payload.guestCount());
            }
        } catch (ApiException error) {
            throw ApiException.conflict(error.getMessage());
        }
    }

    @Override
    public TableChangeResponse withdraw(UUID actorId, UUID requestId) {
        Employee user = currentUser.require(actorId, Role.WAITER);
        restaurantLock.acquire();
        ApprovalRequest request = pending(requestId);
        if (!request.getRequestedBy().getId().equals(actorId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Bạn chỉ được rút yêu cầu do mình tạo.");
        }
        request.setStatus(ApprovalRequest.Status.WITHDRAWN);
        request.setDecidedAt(Instant.now());
        writes.commit(user, "withdraw-table-change");
        return response(request);
    }

    private List<UUID> involvedSessions(UUID... sessionIds) {
        return java.util.Arrays.stream(sessionIds)
                .map(id -> db.get(TableSession.class, id.toString()).getBill().getSessions())
                .flatMap(java.util.Collection::stream)
                .map(TableSession::getId)
                .distinct()
                .toList();
    }

    private ApprovalRequest pending(UUID id) {
        ApprovalRequest request =
                requests.findById(id)
                        .filter(r -> TYPES.contains(r.getType()))
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.NOT_FOUND,
                                                "Không tìm thấy yêu cầu gộp/tách bàn."));
        if (request.getStatus() != ApprovalRequest.Status.PENDING) {
            throw ApiException.conflict("Yêu cầu đã được xử lý.");
        }
        return request;
    }

    private TableChangeResponse response(ApprovalRequest request) {
        TableSession session = db.get(TableSession.class, request.getTargetId().toString());
        boolean merge = request.getType() == ApprovalRequest.Type.TABLE_MERGE;
        MergePayload merged =
                merge ? json.readValue(request.getPayload(), MergePayload.class) : null;
        SplitPayload split =
                merge ? null : json.readValue(request.getPayload(), SplitPayload.class);
        TableSession source =
                merge ? db.get(TableSession.class, merged.sourceSessionId().toString()) : null;
        RestaurantTable target =
                merge ? null : db.get(RestaurantTable.class, split.targetTableId().toString());
        List<TableChangeResponse.Item> items =
                merge
                        ? List.of()
                        : split.items().stream()
                                .map(
                                        line -> {
                                            OrderItem item =
                                                    db.get(
                                                            OrderItem.class,
                                                            line.itemId().toString());
                                            return new TableChangeResponse.Item(
                                                    line.itemId(),
                                                    item.getItemName(),
                                                    line.quantity() == null
                                                            ? item.getQuantity()
                                                            : line.quantity());
                                        })
                                .toList();
        return new TableChangeResponse(
                request.getId(),
                code("Y", request),
                merge ? TableChangeRequest.Type.MERGE : TableChangeRequest.Type.SPLIT,
                request.getStatus(),
                session.getId(),
                session.getTable().getCode(),
                source == null ? null : source.getId(),
                source == null ? null : source.getTable().getCode(),
                target == null ? null : target.getId(),
                target == null ? null : target.getCode(),
                items,
                split == null ? null : split.guestCount(),
                request.getReason(),
                person(request.getRequestedBy()),
                request.getCreatedAt(),
                person(request.getDecidedBy()),
                request.getDecidedAt(),
                request.getDecisionNote());
    }

    private TableChangeResponse.Person person(Employee user) {
        return user == null
                ? null
                : new TableChangeResponse.Person(user.getId(), user.getFullName());
    }
}
