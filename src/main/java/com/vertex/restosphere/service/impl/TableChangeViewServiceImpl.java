package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.dto.response.TableChangeViewResponse;
import com.vertex.restosphere.dto.response.TableChangeViewResponse.Item;
import com.vertex.restosphere.dto.response.TableChangeViewResponse.Person;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.repository.ApprovalRequestRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.TableChangeViewService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TableChangeViewServiceImpl implements TableChangeViewService {
    private final CurrentUserService currentUser;
    private final ApprovalRequestRepository approvals;
    private final WorkspaceStore store;

    @Transactional(readOnly = true)
    @Override
    public List<TableChangeViewResponse> list(UUID actorId, ApprovalRequest.Status status) {
        currentUser.require(actorId, Role.WAITER, Role.CASHIER, Role.MANAGER);
        return approvals.findByTypeInOrderByCreatedAtAsc(PendingTableChanges.TYPES).stream()
                .filter(r -> status == null || r.getStatus() == status)
                .map(this::view)
                .toList();
    }

    private TableChangeViewResponse view(ApprovalRequest r) {
        TableSession session = store.get(TableSession.class, r.getTargetId().toString());
        boolean merge = r.getType() == ApprovalRequest.Type.MERGE_TABLE;
        TableSession other = null;
        RestaurantTable target = null;
        List<Item> items = null;
        Integer guests = null;
        if (merge) {
            other =
                    store.get(
                            TableSession.class,
                            PendingTableChanges.merge(r).otherSessionId().toString());
        } else {
            var split = PendingTableChanges.split(r);
            target = store.get(RestaurantTable.class, split.targetTableId().toString());
            guests = split.guestCount();
            items = split.items().stream().map(this::item).toList();
        }
        return new TableChangeViewResponse(
                r.getId(),
                Values.code("R", r),
                merge ? "MERGE" : "SPLIT",
                r.getStatus().name(),
                session.getId(),
                session.getTable().getCode(),
                other == null ? null : other.getId(),
                other == null ? null : other.getTable().getCode(),
                target == null ? null : target.getId(),
                target == null ? null : target.getCode(),
                items,
                guests,
                r.getReason(),
                person(r.getRequestedBy()),
                r.getCreatedAt(),
                person(r.getDecidedBy()),
                r.getDecidedAt(),
                r.getDecisionNote());
    }

    private Item item(SplitItemRequest i) {
        OrderItem line = store.get(OrderItem.class, i.itemId().toString());
        return new Item(
                i.itemId(),
                line.getItemName(),
                i.quantity() == null ? line.getQuantity() : i.quantity());
    }

    private static Person person(Employee e) {
        return e == null ? null : new Person(e.getId(), e.getFullName());
    }
}
