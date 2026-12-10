package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.dto.response.SessionChangeResponse;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.TableSessionService;
import com.vertex.restosphere.service.WorkspaceCommit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class TableSessionServiceImpl implements TableSessionService {

    private static final String NEEDS_APPROVAL =
            "Bàn đã gọi món nên cần thu ngân hoặc quản lý duyệt. Hãy gửi yêu cầu ghép/tách.";

    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final WorkspaceCommit writes;
    private final TableChanges changes;
    private final PendingTableChanges pending;

    @Override
    public SessionChangeResponse merge(
            UUID actorId, UUID targetSessionId, UUID sourceSessionId, UUID representativeTableId) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.WAITER);
        restaurantLock.acquire();
        pending.requireNone(targetSessionId, sourceSessionId);
        var plan =
                changes.checkMerge(user, targetSessionId, sourceSessionId, representativeTableId);
        if (user.getRole() == Role.WAITER && changes.needsApproval(plan)) {
            throw ApiException.conflict(NEEDS_APPROVAL);
        }
        SessionChangeResponse result = changes.merge(plan);
        writes.commit(user, "merge-sessions");
        return result;
    }

    @Override
    public SessionChangeResponse changeRepresentative(UUID actorId, UUID sessionId, UUID tableId) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.WAITER);
        restaurantLock.acquire();
        SessionChangeResponse result = changes.changeRepresentative(user, sessionId, tableId);
        writes.commit(user, "change-representative-table");
        return result;
    }

    @Override
    public SessionChangeResponse split(
            UUID actorId,
            UUID sessionId,
            UUID targetTableId,
            List<SplitItemRequest> items,
            int guestCount) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.WAITER);
        restaurantLock.acquire();
        pending.requireNone(sessionId);
        var plan = changes.checkSplit(user, sessionId, targetTableId, items, guestCount);
        if (user.getRole() == Role.WAITER && changes.needsApproval(plan)) {
            throw ApiException.conflict(NEEDS_APPROVAL);
        }
        SessionChangeResponse result = changes.split(plan);
        writes.commit(user, "split-session");
        return result;
    }

    @Override
    public SessionChangeResponse move(UUID actorId, UUID sessionId, UUID targetTableId) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.WAITER);
        restaurantLock.acquire();
        pending.requireNone(sessionId);
        SessionChangeResponse result = changes.move(user, sessionId, targetTableId);
        writes.commit(user, "move-session");
        return result;
    }
}
