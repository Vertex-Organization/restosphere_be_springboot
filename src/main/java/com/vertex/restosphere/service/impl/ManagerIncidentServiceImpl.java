package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.dto.request.ManagerIncidentUpdateRequest;
import com.vertex.restosphere.dto.response.ManagerIncidentResponse;
import com.vertex.restosphere.entity.AuditLog;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Incident;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.EmployeeRepository;
import com.vertex.restosphere.repository.IncidentRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.ManagerIncidentService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.ServiceWorkflow;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ManagerIncidentServiceImpl implements ManagerIncidentService {

    private static final int AUDIT_MAX = 4000;

    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final IncidentRepository incidents;
    private final EmployeeRepository users;
    private final ServiceWorkflow serviceWorkflow;
    private final AuditLogRepository auditLogs;

    @Transactional(readOnly = true)
    @Override
    public List<ManagerIncidentResponse> list(UUID actorId) {
        currentUser.require(actorId, Role.ADMIN, Role.MANAGER);
        return incidents.findAllByOrderByCreatedAtDesc().stream()
                .map(ManagerIncidentResponse::from)
                .toList();
    }

    @Transactional
    @Override
    public ManagerIncidentResponse update(UUID actorId, UUID id, ManagerIncidentUpdateRequest req) {
        restaurantLock.acquire();
        Employee actor = currentUser.require(actorId, Role.ADMIN, Role.MANAGER);
        Incident i =
                incidents
                        .findWithDetailsById(id)
                        .orElseThrow(() -> ApiException.notFound("Incident"));
        if (i.getStatus() == Incident.Status.CLOSED) {
            throw ApiException.conflict("Sự cố đã đóng, không thể mở lại.");
        }
        if (i.getStatus() == Incident.Status.RESOLVED
                && req.status() != Incident.Status.CLOSED) {
            throw ApiException.conflict("Sự cố đã xử lý chỉ có thể chuyển sang đã đóng.");
        }
        if (req.status() == Incident.Status.CLOSED
                && i.getStatus() != Incident.Status.RESOLVED) {
            throw ApiException.conflict("Cần xử lý sự cố trước khi đóng.");
        }
        if (req.status() == Incident.Status.CLOSED
                && (req.assigneeId() != null || req.reply() != null)) {
            throw bad("Đóng sự cố phải giữ nguyên người xử lý và cách xử lý.");
        }
        String reply = req.reply() == null || req.reply().isBlank() ? null : req.reply().strip();
        if (reply != null && reply.length() < 5) {
            throw bad("Reply must be at least 5 characters");
        }
        Employee oldAssignee = i.getAssignee();
        Employee assignee = oldAssignee;
        if (req.assigneeId() != null) {
            assignee =
                    users.findById(req.assigneeId())
                            .filter(Employee::isEnabled)
                            .orElseThrow(() -> bad("Assignee must be an active employee"));
        }
        if (req.status() == Incident.Status.RESOLVED) {
            if (assignee == null || !assignee.isEnabled()) {
                throw bad("Resolved incident needs an active assignee");
            }
            if (reply == null) {
                throw bad("Resolution is required");
            }
        }

        boolean assigneeChanged = !sameUser(oldAssignee, assignee);
        boolean replyChanged = reply != null && !reply.equals(i.getResolution());
        Incident.Status oldStatus = i.getStatus();
        if (!assigneeChanged && oldStatus == req.status() && !replyChanged) {
            return ManagerIncidentResponse.from(i);
        }

        i.setAssignee(assignee);
        i.setStatus(req.status());
        if (reply != null) {
            i.setResolution(reply);
        }
        if (req.status() == Incident.Status.RESOLVED) {
            i.setResolvedAt(Instant.now());
        }
        serviceWorkflow.notify(
                Role.KITCHEN,
                "INCIDENT_REPLY",
                "Incident updated",
                reply != null ? reply : req.status().name(),
                i.getId().toString());

        StringBuilder text =
                new StringBuilder("Cập nhật sự cố ")
                        .append(ManagerIncidentResponse.code(i))
                        .append(" (")
                        .append(typeName(i.getType()))
                        .append("): ")
                        .append(statusName(oldStatus))
                        .append(" → ")
                        .append(statusName(req.status()));
        if (assigneeChanged) {
            text.append(" · giao cho ").append(assignee.getFullName());
        }
        if (replyChanged) {
            text.append(" · phản hồi: ").append(reply);
        }
        AuditLog log = new AuditLog();
        log.setActor(actor);
        log.setAction("INCIDENT_UPDATED");
        log.setTargetType("INCIDENT");
        log.setTargetId(i.getId());
        log.setDescription(
                text.length() > AUDIT_MAX ? text.substring(0, AUDIT_MAX) : text.toString());
        auditLogs.save(log);
        incidents.flush();
        return ManagerIncidentResponse.from(i);
    }

    private static boolean sameUser(Employee a, Employee b) {
        return Objects.equals(a == null ? null : a.getId(), b == null ? null : b.getId());
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }

    private static String statusName(Incident.Status s) {
        return switch (s) {
            case OPEN -> "Chưa xử lý";
            case ACKNOWLEDGED -> "Đã tiếp nhận";
            case RESOLVED -> "Đã xử lý";
            case CLOSED -> "Đã đóng";
        };
    }

    private static String typeName(String type) {
        return switch (type) {
            case "OUT_OF_STOCK" -> "Hết nguyên liệu";
            case "EQUIPMENT" -> "Thiết bị hỏng";
            case "CANNOT_PREPARE" -> "Không thể chế biến";
            case "NOTE_CLARIFICATION" -> "Cần xác nhận ghi chú";
            case "OTHER" -> "Sự cố khác";
            default -> type;
        };
    }
}
