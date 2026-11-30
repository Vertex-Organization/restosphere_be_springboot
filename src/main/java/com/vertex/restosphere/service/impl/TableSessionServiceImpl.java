package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.dto.response.SessionChangeResponse;
import com.vertex.restosphere.entity.Employee;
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

    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final WorkspaceCommit writes;
    private final TableChanges changes;
    private final PendingTableChanges pending;

    @Override
    public SessionChangeResponse merge(UUID actorId, UUID targetSessionId, UUID sourceSessionId) {
        Employee user = currentUser.require(actorId, Role.ADMIN);
        restaurantLock.acquire();
        var plan = changes.checkMerge(user, targetSessionId, sourceSessionId);
        SessionChangeResponse result = changes.merge(plan);
        writes.commit(user, "merge-sessions");
        return result;
    }

    @Override
    public SessionChangeResponse split(
            UUID actorId,
            UUID sessionId,
            UUID targetTableId,
            List<SplitItemRequest> items,
            int guestCount) {
        Employee user = currentUser.require(actorId, Role.ADMIN);
        restaurantLock.acquire();
        var plan = changes.checkSplit(user, sessionId, targetTableId, items, guestCount);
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
