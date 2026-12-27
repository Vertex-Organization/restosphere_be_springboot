package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.AccountStatus;
import com.vertex.restosphere.common.enums.AdminAuditAction;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.util.EmailUtils;
import com.vertex.restosphere.dto.request.CreateEmployeeRequest;
import com.vertex.restosphere.dto.response.AdminEmployeeResponse;
import com.vertex.restosphere.entity.AuditLog;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.CashierShiftRepository;
import com.vertex.restosphere.repository.EmployeeRepository;
import com.vertex.restosphere.repository.RefreshTokenRepository;
import com.vertex.restosphere.repository.TableSessionRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.AdminEmployeeService;
import com.vertex.restosphere.service.RestaurantLock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class AdminEmployeeServiceImpl implements AdminEmployeeService {

    private static final String PHONE_PATTERN = "\\+?[0-9]{8,15}";

    private final EmployeeRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final AuditLogRepository auditLogs;
    private final TableSessionRepository tableSessions;
    private final CashierShiftRepository cashierShifts;
    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final PasswordEncoder passwordEncoder;

    @Transactional(readOnly = true)
    @Override
    public List<AdminEmployeeResponse> list(UUID actorId) {
        currentUser.require(actorId, Role.ADMIN);
        return users.findAllByOrderByCreatedAtDesc().stream()
                .map(AdminEmployeeResponse::from)
                .toList();
    }

    @Override
    public AdminEmployeeResponse updateStatus(UUID actorId, UUID targetId, AccountStatus status) {
        restaurantLock.acquire();
        Employee actor = currentUser.require(actorId, Role.ADMIN);
        if (actor.getId().equals(targetId)) {
            throw ApiException.conflict("Cannot change your own access");
        }
        Employee target =
                users.findById(targetId).orElseThrow(() -> ApiException.notFound("Employee"));
        boolean enable = status == AccountStatus.ACTIVE;
        if (target.isEnabled() == enable) {
            return AdminEmployeeResponse.from(target);
        }
        if (!enable
                && target.getRole() == Role.WAITER
                && tableSessions.existsByWaiterIdAndStatusNot(
                        targetId, TableSession.Status.CLOSED)) {
            throw ApiException.conflict(
                    "Không thể khóa tài khoản: nhân viên phục vụ này đang phụ trách bàn."
                            + " Hãy chuyển hoặc đóng các bàn trước.");
        }
        target.setEnabled(enable);
        if (!enable
                && target.getRole() == Role.ADMIN
                && users.countByRoleAndEnabledTrue(Role.ADMIN) == 0) {
            throw ApiException.conflict("Cannot remove last active administrator");
        }
        if (!enable) {
            refreshTokens.revokeAllByUser(target.getId(), Instant.now());
        }

        AuditLog log = new AuditLog();
        log.setActor(actor);
        log.setAction(
                (enable ? AdminAuditAction.ACCOUNT_UNLOCKED : AdminAuditAction.ACCOUNT_LOCKED)
                        .name());
        log.setTargetType("USER");
        log.setTargetId(target.getId());
        log.setDescription(target.getEmail());
        auditLogs.save(log);
        return AdminEmployeeResponse.from(target);
    }

    @Override
    public AdminEmployeeResponse updateRole(UUID actorId, UUID targetId, Role role) {
        restaurantLock.acquire();
        Employee actor = currentUser.require(actorId, Role.ADMIN);
        if (actor.getId().equals(targetId)) {
            throw ApiException.conflict("Cannot change your own access");
        }
        Employee target =
                users.findById(targetId).orElseThrow(() -> ApiException.notFound("Employee"));
        if (target.getRole() == role) {
            return AdminEmployeeResponse.from(target);
        }
        if (target.getRole() == Role.ADMIN
                && target.isEnabled()
                && users.countByRoleAndEnabledTrue(Role.ADMIN) <= 1) {
            throw ApiException.conflict("Cannot remove last active administrator");
        }
        if (tableSessions.existsByWaiterIdAndStatusNot(targetId, TableSession.Status.CLOSED)
                || cashierShifts.existsByCashierIdAndClosedAtIsNull(targetId)) {
            throw ApiException.conflict("Account has active work");
        }
        Role oldRole = target.getRole();
        target.setRole(role);

        AuditLog log = new AuditLog();
        log.setActor(actor);
        log.setAction(AdminAuditAction.ROLE_CHANGED.name());
        log.setTargetType("USER");
        log.setTargetId(target.getId());
        log.setDescription(target.getEmail() + ": " + oldRole + " → " + role);
        auditLogs.save(log);
        return AdminEmployeeResponse.from(target);
    }

    @Override
    public AdminEmployeeResponse create(UUID actorId, CreateEmployeeRequest req) {
        restaurantLock.acquire();
        Employee actor = currentUser.require(actorId, Role.ADMIN);
        String email = EmailUtils.normalize(req.email());
        if (users.existsByEmail(email)) {
            throw ApiException.conflict("Email already exists");
        }
        String phone = req.phone();
        if (phone == null ? req.role() != Role.ADMIN : !phone.matches(PHONE_PATTERN)) {
            throw ApiException.badRequest("Số điện thoại không hợp lệ.");
        }
        if (phone != null && users.existsByPhone(phone)) {
            throw ApiException.conflict("Số điện thoại đã tồn tại.");
        }
        Employee user = new Employee();
        user.setEmail(email);
        user.setFullName(req.fullName().strip());
        user.setPhone(phone);
        user.setRole(req.role());
        user.setEnabled(true);
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        users.saveAndFlush(user);

        AuditLog log = new AuditLog();
        log.setActor(actor);
        log.setAction(AdminAuditAction.USER_CREATED.name());
        log.setTargetType("USER");
        log.setTargetId(user.getId());
        log.setDescription(email + ": " + req.role());
        auditLogs.save(log);
        return AdminEmployeeResponse.from(user);
    }
}
