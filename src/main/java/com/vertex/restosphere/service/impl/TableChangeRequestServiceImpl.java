package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.dto.request.ApprovalDecisionRequest;
import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.dto.request.TableMergeRequest;
import com.vertex.restosphere.dto.request.TableSplitRequest;
import com.vertex.restosphere.dto.response.TableChangeRequestResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Notification;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.ApprovalRequestRepository;
import com.vertex.restosphere.repository.NotificationRepository;
import com.vertex.restosphere.repository.TableSessionRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.ServiceWorkflow;
import com.vertex.restosphere.service.TableChangeRequestService;
import com.vertex.restosphere.service.WorkspaceCommit;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class TableChangeRequestServiceImpl implements TableChangeRequestService {
    private static final String TARGET = "TABLE_SESSION";
    private static final int MIN_REJECT = 5;
    private static final int MAX_NOTE = 200;

    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final WorkspaceCommit writes;
    private final ServiceWorkflow events;
    private final TableChanges changes;
    private final PendingTableChanges pending;
    private final ApprovalRequestRepository approvals;
    private final NotificationRepository notifications;
    private final TableSessionRepository sessions;

    @Override
    public TableChangeRequestResponse requestMerge(
            UUID actorId, UUID sessionId, TableMergeRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.WAITER);
        restaurantLock.acquire();
        pending.requireNone(sessionId, req.otherSessionId());
        var plan =
                changes.checkMerge(
                        user, sessionId, req.otherSessionId(), req.representativeTableId());
        if (user.getRole() == Role.WAITER) {
            var change = changes.merge(plan);
            writes.commit(user, "merge-sessions");
            return TableChangeRequestResponse.done(
                    ApprovalRequest.Type.MERGE_TABLE,
                    sessionId,
                    req.otherSessionId(),
                    null,
                    null,
                    null,
                    change);
        }
        ApprovalRequest r =
                create(
                        ApprovalRequest.Type.MERGE_TABLE,
                        sessionId,
                        reasonOr(req.reason(), "Ghép bàn"),
                        PendingTableChanges.write(
                                new PendingTableChanges.MergePayload(
                                        req.otherSessionId(), req.representativeTableId())),
                        user);
        announce(
                r,
                "Yêu cầu ghép bàn",
                "Ghép bàn "
                        + plan.source().getTable().getCode()
                        + " vào bàn "
                        + plan.target().getTable().getCode());
        writes.commit(user, "request-merge-tables");
        return TableChangeRequestResponse.from(r);
    }

    @Override
    public TableChangeRequestResponse requestSplit(
            UUID actorId, UUID sessionId, TableSplitRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.WAITER);
        restaurantLock.acquire();
        pending.requireNone(sessionId);
        List<SplitItemRequest> items = req.items() == null ? List.of() : req.items();
        var plan =
                changes.checkSplit(user, sessionId, req.targetTableId(), items, req.guestCount());
        if (user.getRole() == Role.WAITER) {
            var change = changes.split(plan);
            writes.commit(user, "split-session");
            return TableChangeRequestResponse.done(
                    ApprovalRequest.Type.SPLIT_TABLE,
                    sessionId,
                    null,
                    req.targetTableId(),
                    req.guestCount(),
                    items,
                    change);
        }
        ApprovalRequest r =
                create(
                        ApprovalRequest.Type.SPLIT_TABLE,
                        sessionId,
                        reasonOr(req.reason(), "Tách bàn"),
                        PendingTableChanges.write(
                                new PendingTableChanges.SplitPayload(
                                        req.targetTableId(), req.guestCount(), items)),
                        user);
        announce(
                r,
                "Yêu cầu tách bàn",
                "Tách bàn "
                        + plan.from().getTable().getCode()
                        + " sang bàn "
                        + plan.table().getCode());
        writes.commit(user, "request-split-table");
        return TableChangeRequestResponse.from(r);
    }

    @Override
    public TableChangeRequestResponse withdraw(UUID actorId, UUID sessionId, UUID requestId) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.WAITER);
        restaurantLock.acquire();
        ApprovalRequest r = find(requestId);
        if (!r.getTargetId().equals(sessionId)) {
            throw ApiException.notFound("Request");
        }
        if (user.getRole() != Role.ADMIN && !r.getRequestedBy().getId().equals(user.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Bạn chỉ được rút yêu cầu do mình gửi.");
        }
        requirePending(r);
        r.setStatus(ApprovalRequest.Status.WITHDRAWN);
        writes.commit(user, "withdraw-table-change");
        return TableChangeRequestResponse.from(r);
    }

    @Override
    public TableChangeRequestResponse decide(
            UUID actorId, UUID requestId, ApprovalDecisionRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.MANAGER, Role.CASHIER);
        restaurantLock.acquire();
        ApprovalRequest r = find(requestId);
        requirePending(r);
        if (r.getRequestedBy().getId().equals(user.getId())) {
            throw ApiException.conflict("Không thể tự duyệt yêu cầu của chính mình.");
        }
        boolean approve = Boolean.TRUE.equals(req.approve());
        String note = req.reason() == null ? "" : req.reason().strip();
        if (note.length() > MAX_NOTE || (!approve && note.length() < MIN_REJECT)) {
            throw ApiException.badRequest("reason", "Lý do phải từ 5 đến 200 ký tự.");
        }
        // Requests left from before payments closed them: end them instead of failing forever.
        if (approve
                && PendingTableChanges.sessionsOf(r).stream()
                        .map(sessions::findById)
                        .anyMatch(
                                s ->
                                        s.isEmpty()
                                                || s.get().getStatus()
                                                        == TableSession.Status.CLOSED)) {
            pending.expire(r, PendingTableChanges.PAID_NOTE);
            writes.commit(user, "expire-table-change");
            return TableChangeRequestResponse.from(r);
        }
        String result = approve ? execute(r) : "";
        r.setStatus(approve ? ApprovalRequest.Status.APPROVED : ApprovalRequest.Status.REJECTED);
        r.setDecidedBy(user);
        r.setDecidedAt(Instant.now());
        r.setDecisionNote(note.isEmpty() ? null : note);
        tell(r, approve, note, result);
        writes.commit(user, approve ? "approve-table-change" : "reject-table-change");
        return TableChangeRequestResponse.from(r);
    }

    private String execute(ApprovalRequest r) {
        try {
            if (r.getType() == ApprovalRequest.Type.MERGE_TABLE) {
                var payload = PendingTableChanges.merge(r);
                var plan =
                        changes.checkMerge(
                                null,
                                r.getTargetId(),
                                payload.otherSessionId(),
                                payload.representativeTableId());
                changes.merge(plan);
                return "Đã ghép bàn "
                        + plan.source().getTable().getCode()
                        + " vào bàn "
                        + plan.target().getTable().getCode();
            }
            var payload = PendingTableChanges.split(r);
            var plan =
                    changes.checkSplit(
                            null,
                            r.getTargetId(),
                            payload.targetTableId(),
                            payload.items(),
                            payload.guestCount());
            changes.split(plan);
            return "Đã tách bàn "
                    + plan.from().getTable().getCode()
                    + " sang bàn "
                    + plan.table().getCode();
        } catch (ApiException e) {
            if (e.getStatus() == HttpStatus.CONFLICT) {
                throw e;
            }
            String message =
                    e.getStatus() == HttpStatus.NOT_FOUND
                            ? "Bàn hoặc phiên trong yêu cầu không còn tồn tại."
                            : e.getMessage();
            throw ApiException.conflict(message);
        }
    }

    private ApprovalRequest create(
            ApprovalRequest.Type type, UUID sessionId, String reason, String payload, Employee by) {
        var r = new ApprovalRequest();
        r.setType(type);
        r.setTargetType(TARGET);
        r.setTargetId(sessionId);
        r.setReason(reason);
        r.setPayload(payload);
        r.setRequestedBy(by);
        return approvals.saveAndFlush(r);
    }

    private void announce(ApprovalRequest r, String title, String body) {
        events.notify(Role.CASHIER, "TABLE_CHANGE_REQUEST", title, body, r.getId().toString());
        events.notify(Role.MANAGER, "TABLE_CHANGE_REQUEST", title, body, r.getId().toString());
    }

    private void tell(ApprovalRequest r, boolean approve, String note, String result) {
        String what = r.getType() == ApprovalRequest.Type.MERGE_TABLE ? "ghép bàn" : "tách bàn";
        var n = new Notification();
        n.setRecipient(r.getRequestedBy());
        n.setKind("TABLE_CHANGE_DECIDED");
        n.setTitle(
                approve ? "Yêu cầu " + what + " đã được duyệt" : "Yêu cầu " + what + " bị từ chối");
        n.setBody(approve ? result : note);
        n.setPath(r.getId().toString());
        notifications.save(n);
    }

    private ApprovalRequest find(UUID id) {
        ApprovalRequest r =
                approvals.findById(id).orElseThrow(() -> ApiException.notFound("Request"));
        if (!PendingTableChanges.TYPES.contains(r.getType())) {
            throw ApiException.notFound("Request");
        }
        return r;
    }

    private static void requirePending(ApprovalRequest r) {
        if (r.getStatus() != ApprovalRequest.Status.PENDING) {
            throw ApiException.conflict("Yêu cầu đã được xử lý.");
        }
    }

    private static String reasonOr(String raw, String fallback) {
        return raw == null || raw.isBlank() ? fallback : raw.strip();
    }
}
