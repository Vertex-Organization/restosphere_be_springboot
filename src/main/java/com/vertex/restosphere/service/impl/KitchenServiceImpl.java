package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.dto.request.KitchenItemRef;
import com.vertex.restosphere.dto.response.KitchenOrderItemResponse;
import com.vertex.restosphere.dto.response.KitchenOrderResponse;
import com.vertex.restosphere.dto.response.KitchenPreorderResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.AuditLog;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Order;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.ReservationItem;
import com.vertex.restosphere.entity.ReservationTable;
import com.vertex.restosphere.entity.RestaurantSettings;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.OrderItemRepository;
import com.vertex.restosphere.repository.OrderRepository;
import com.vertex.restosphere.repository.RestaurantSettingsRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.KitchenService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.ServiceWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class KitchenServiceImpl implements KitchenService {
    private static final List<String> HISTORY_ACTIONS = List.of("start", "complete", "reject");
    private static final Set<OrderItem.Status> REJECTABLE =
            Set.of(OrderItem.Status.SUBMITTED, OrderItem.Status.PREPARING);
    // How far back the board and the history page reach for finished work (bug #16).
    private static final java.time.Duration HISTORY_WINDOW = java.time.Duration.ofHours(24);
    private static final Set<OrderItem.Status> UNFINISHED =
            Set.of(OrderItem.Status.SUBMITTED, OrderItem.Status.PREPARING, OrderItem.Status.READY);
    private static final int MIN_REASON_LENGTH = 5;
    private static final int MAX_REASON_LENGTH = 200;

    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final WorkspaceStore store;
    private final ServiceWorkflow workflow;
    private final BillingWorkflow billing;
    private final OrderRepository orders;
    private final OrderItemRepository orderItems;
    private final AuditLogRepository auditLogs;
    private final RestaurantSettingsRepository settings;

    @Transactional(readOnly = true)
    @Override
    public List<KitchenOrderResponse> listOrders(UUID actorId, OrderItem.Status status) {
        currentUser.require(actorId, Role.ADMIN, Role.KITCHEN);
        List<Order> found =
                orders.findForKitchen(
                        Order.Status.SUBMITTED,
                        TableSession.Status.CLOSED,
                        Instant.now().minus(HISTORY_WINDOW),
                        UNFINISHED);
        if (found.isEmpty()) {
            return List.of();
        }

        Map<UUID, List<OrderItem>> itemsByOrder =
                orderItems.findByOrderIdIn(found.stream().map(Order::getId).toList()).stream()
                        .filter(i -> status == null || i.getStatus() == status)
                        .sorted(Comparator.comparing(OrderItem::getCreatedAt))
                        .collect(Collectors.groupingBy(i -> i.getOrder().getId()));
        Map<UUID, List<AuditLog>> logsByItem =
                history(
                        itemsByOrder.values().stream()
                                .flatMap(List::stream)
                                .map(OrderItem::getId)
                                .toList());

        Map<UUID, ApprovalRequest> cancels =
                cancelRequests(
                        itemsByOrder.values().stream()
                                .flatMap(List::stream)
                                .map(OrderItem::getId)
                                .toList());

        return found.stream()
                .filter(o -> itemsByOrder.containsKey(o.getId()))
                .map(o -> toResponse(o, itemsByOrder.get(o.getId()), logsByItem, cancels))
                .toList();
    }

    @Transactional
    @Override
    public List<KitchenOrderItemResponse> start(UUID actorId, List<KitchenItemRef> refs) {
        return transition(actorId, "start", refs, null);
    }

    @Transactional
    @Override
    public List<KitchenOrderItemResponse> complete(UUID actorId, List<KitchenItemRef> refs) {
        return transition(actorId, "complete", refs, null);
    }

    @Transactional
    @Override
    public List<KitchenOrderItemResponse> reject(
            UUID actorId, UUID itemId, long version, String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < MIN_REASON_LENGTH || trimmed.length() > MAX_REASON_LENGTH) {
            throw Values.invalid("reason", "Lý do từ chối phải từ 5 đến 200 ký tự.");
        }
        return transition(
                actorId,
                "reject",
                List.of(new KitchenItemRef(itemId.toString(), version)),
                trimmed);
    }

    /** A dish a waiter asked to cancel is frozen until a manager or cashier decides. */
    private void requireNoPendingCancel(OrderItem item) {
        boolean pending =
                !store.query(
                                ApprovalRequest.class,
                                "from ApprovalRequest r where r.type=?1 and r.status=?2 and"
                                        + " r.targetId=?3",
                                ApprovalRequest.Type.CANCEL_ITEM,
                                ApprovalRequest.Status.PENDING,
                                item.getId())
                        .isEmpty();
        if (pending) {
            throw ApiException.conflict(
                    "Món đang chờ duyệt hủy, chưa thể bắt đầu, hoàn thành hay từ chối. Đợi quản lý"
                            + " hoặc thu ngân quyết định.");
        }
    }

    private static void requireTransition(String type, OrderItem item) {
        boolean allowed =
                switch (type) {
                    case "start" -> item.getStatus() == OrderItem.Status.SUBMITTED;
                    case "complete" -> item.getStatus() == OrderItem.Status.PREPARING;
                    default -> REJECTABLE.contains(item.getStatus());
                };
        if (allowed) {
            return;
        }
        if (type.equals("reject")) {
            throw ApiException.conflict("Không từ chối được món đã xong, đã phục vụ hoặc đã hủy.");
        }
        throw ApiException.conflict("Invalid item transition");
    }

    private List<KitchenOrderItemResponse> transition(
            UUID actorId, String type, List<KitchenItemRef> refs, String reason) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.KITCHEN);
        if (refs == null || refs.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Select at least one item");
        }
        restaurantLock.acquire();

        Set<UUID> seen = new HashSet<>();
        List<OrderItem> items = new ArrayList<>();
        for (KitchenItemRef ref : refs) {
            OrderItem item = store.get(OrderItem.class, ref.id());
            if (!seen.add(item.getId())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Duplicate item");
            }
            if (ref.version() != item.getVersion()) {
                throw ApiException.conflict("Item changed; refresh");
            }
            requireTransition(type, item);
            requireNoPendingCancel(item);
            items.add(item);
        }
        for (OrderItem item : items) {
            String session = item.getOrder().getSession().getId().toString();
            String table = "Bàn " + item.getOrder().getSession().getBill().representativeCode(item.getOrder().getSession());
            switch (type) {
                case "start" -> {
                    item.setStatus(OrderItem.Status.PREPARING);
                    item.setChef(user);
                    item.setStartedAt(Instant.now());
                }
                case "complete" -> {
                    item.setStatus(OrderItem.Status.READY);
                    item.setReadyAt(Instant.now());
                    workflow.notify(
                            Role.WAITER,
                            "READY",
                            "Món đã xong",
                            table + " · " + item.getItemName(),
                            session);
                }
                default -> {
                    item.setStatus(OrderItem.Status.REJECTED);
                    item.setRejectionReason(reason);
                    Bill bill = billing.bill(item.getOrder().getSession());
                    billing.cancelPayosLinks(bill, "Món bị bếp từ chối");
                    billing.recalculate(bill);
                    String body = table + " · " + item.getItemName() + ": " + reason;
                    for (Role role : List.of(Role.WAITER, Role.MANAGER)) {
                        workflow.notify(role, "ITEM_REJECTED", "Bếp từ chối món", body, session);
                    }
                }
            }
            workflow.audit(user, type, item.getId(), "ORDER_ITEM", type);
        }

        RestaurantSettings s = settings.findBySingletonKey(1).orElseGet(() -> store.lock());
        s.setRevision(s.getRevision() + 1);
        orderItems.flush();
        List<UUID> ids = items.stream().map(OrderItem::getId).toList();
        Map<UUID, List<AuditLog>> logs = history(ids);
        Map<UUID, ApprovalRequest> cancels = cancelRequests(ids);
        return items.stream()
                .map(
                        i ->
                                toResponse(
                                        i,
                                        logs.getOrDefault(i.getId(), List.of()),
                                        cancels.get(i.getId())))
                .toList();
    }

    static final int PREORDER_WINDOW_HOURS = 3;

    // Confirmed bookings due soon (or already late but not yet no-show) that have a preorder.
    @Transactional(readOnly = true)
    @Override
    public List<KitchenPreorderResponse> listPreorders(UUID actorId) {
        currentUser.require(actorId, Role.ADMIN, Role.KITCHEN);
        Instant now = Instant.now();
        List<Reservation> due =
                store.query(
                        Reservation.class,
                        "from Reservation r where r.status=?1 and r.startsAt<=?2 and exists"
                                + " (select 1 from ReservationItem i where i.reservation=r)"
                                + " order by r.startsAt, r.createdAt",
                        Reservation.Status.CONFIRMED,
                        now.plusSeconds(PREORDER_WINDOW_HOURS * 3600L));
        if (due.isEmpty()) {
            return List.of();
        }
        long lead = settings.findBySingletonKey(1).orElseGet(store::lock).getPreorderLeadMinutes();
        Map<UUID, List<ReservationItem>> items =
                store
                        .query(
                                ReservationItem.class,
                                "from ReservationItem i join fetch i.menuItem where i.reservation"
                                        + " in ?1 order by i.createdAt, i.id",
                                due)
                        .stream()
                        .collect(Collectors.groupingBy(i -> i.getReservation().getId()));
        Map<UUID, List<String>> tables =
                store
                        .query(
                                ReservationTable.class,
                                "from ReservationTable a join fetch a.table where a.reservation"
                                        + " in ?1",
                                due)
                        .stream()
                        .collect(
                                Collectors.groupingBy(
                                        a -> a.getReservation().getId(),
                                        Collectors.mapping(
                                                a -> a.getTable().getCode(), Collectors.toList())));
        return due.stream()
                .map(
                        r ->
                                new KitchenPreorderResponse(
                                        r.getId(),
                                        r.getCode(),
                                        r.getCustomerName(),
                                        r.getGuestCount(),
                                        tables.getOrDefault(r.getId(), List.of()),
                                        r.getStartsAt(),
                                        r.getStartsAt().minusSeconds(lead * 60),
                                        items.get(r.getId()).stream()
                                                .map(KitchenServiceImpl::preorderItem)
                                                .toList()))
                .toList();
    }

    @Transactional
    @Override
    public List<KitchenPreorderResponse.Item> startPreorder(
            UUID actorId, List<KitchenItemRef> refs) {
        return preorderTransition(actorId, "start", refs, null);
    }

    @Transactional
    @Override
    public List<KitchenPreorderResponse.Item> completePreorder(
            UUID actorId, List<KitchenItemRef> refs) {
        return preorderTransition(actorId, "complete", refs, null);
    }

    @Transactional
    @Override
    public List<KitchenPreorderResponse.Item> rejectPreorder(
            UUID actorId, UUID itemId, long version, String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < MIN_REASON_LENGTH || trimmed.length() > MAX_REASON_LENGTH) {
            throw Values.invalid("reason", "Lý do từ chối phải từ 5 đến 200 ký tự.");
        }
        return preorderTransition(
                actorId,
                "reject",
                List.of(new KitchenItemRef(itemId.toString(), version)),
                trimmed);
    }

    private List<KitchenPreorderResponse.Item> preorderTransition(
            UUID actorId, String type, List<KitchenItemRef> refs, String reason) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.KITCHEN);
        if (refs == null || refs.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Select at least one item");
        }
        restaurantLock.acquire();
        Set<UUID> seen = new HashSet<>();
        List<ReservationItem> items = new ArrayList<>();
        for (KitchenItemRef ref : refs) {
            ReservationItem item = store.get(ReservationItem.class, ref.id());
            if (!seen.add(item.getId())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Duplicate item");
            }
            if (ref.version() != item.getVersion()) {
                throw ApiException.conflict("Item changed; refresh");
            }
            if (item.getReservation().getStatus() != Reservation.Status.CONFIRMED) {
                throw ApiException.conflict("Chỉ làm món đặt trước của đơn đã xác nhận.");
            }
            boolean allowed =
                    switch (type) {
                        case "start" -> item.getStatus() == ReservationItem.Status.WAITING;
                        case "complete" -> item.getStatus() == ReservationItem.Status.PREPARING;
                        default ->
                                item.getStatus() == ReservationItem.Status.WAITING
                                        || item.getStatus() == ReservationItem.Status.PREPARING;
                    };
            if (!allowed) {
                throw ApiException.conflict(
                        type.equals("reject")
                                ? "Không từ chối được món đã xong hoặc đã hủy."
                                : "Invalid item transition");
            }
            items.add(item);
        }
        Instant now = Instant.now();
        for (ReservationItem item : items) {
            Reservation r = item.getReservation();
            String body = r.getCode() + " · " + item.getMenuItem().getName();
            switch (type) {
                case "start" -> {
                    item.setStatus(ReservationItem.Status.PREPARING);
                    item.setChef(user);
                    item.setStartedAt(now);
                }
                case "complete" -> {
                    item.setStatus(ReservationItem.Status.READY);
                    item.setReadyAt(now);
                    workflow.notify(
                            Role.RECEPTIONIST,
                            "PREORDER_READY",
                            "Món đặt trước đã xong",
                            body,
                            r.getId().toString());
                }
                default -> {
                    item.setStatus(ReservationItem.Status.REJECTED);
                    item.setRejectionReason(reason);
                    for (Role role : List.of(Role.RECEPTIONIST, Role.MANAGER)) {
                        workflow.notify(
                                role,
                                "PREORDER_REJECTED",
                                "Bếp từ chối món đặt trước",
                                body + ": " + reason + " · " + r.getCustomerName() + " " + r.getPhone(),
                                r.getId().toString());
                    }
                }
            }
            workflow.audit(user, type, item.getId(), "RESERVATION_ITEM", type);
        }
        RestaurantSettings s = settings.findBySingletonKey(1).orElseGet(() -> store.lock());
        s.setRevision(s.getRevision() + 1);
        store.flush();
        return items.stream().map(KitchenServiceImpl::preorderItem).toList();
    }

    private static KitchenPreorderResponse.Item preorderItem(ReservationItem i) {
        return new KitchenPreorderResponse.Item(
                i.getId(),
                i.getMenuItem().getId(),
                i.getMenuItem().getName(),
                i.getQuantity(),
                i.getNote() == null ? "" : i.getNote(),
                i.getStatus(),
                i.getVersion(),
                i.getStartedAt(),
                i.getChef() == null ? null : i.getChef().getId(),
                i.getReadyAt(),
                i.getRejectionReason());
    }

    private Map<UUID, List<AuditLog>> history(List<UUID> itemIds) {
        if (itemIds.isEmpty()) {
            return Map.of();
        }
        return auditLogs
                .findByTargetTypeAndTargetIdInAndActionInOrderByCreatedAtAsc(
                        "ORDER_ITEM", itemIds, HISTORY_ACTIONS)
                .stream()
                .collect(Collectors.groupingBy(AuditLog::getTargetId));
    }

    /**
     * Waiters' cancel requests by dish: the pending one if any, else the approved one, so the board
     * can warn about a pending cancel and the history can show who asked and who approved.
     */
    private Map<UUID, ApprovalRequest> cancelRequests(List<UUID> itemIds) {
        if (itemIds.isEmpty()) {
            return Map.of();
        }
        return store
                .query(
                        ApprovalRequest.class,
                        "from ApprovalRequest r where r.type=?1 and r.status in ?2 and r.targetId"
                                + " in ?3 order by r.createdAt",
                        ApprovalRequest.Type.CANCEL_ITEM,
                        List.of(ApprovalRequest.Status.PENDING, ApprovalRequest.Status.APPROVED),
                        itemIds)
                .stream()
                .collect(
                        Collectors.toMap(
                                ApprovalRequest::getTargetId,
                                r -> r,
                                (a, b) -> a.getStatus() == ApprovalRequest.Status.PENDING ? a : b));
    }

    private static KitchenOrderItemResponse.Cancel cancel(ApprovalRequest r) {
        if (r == null) {
            return null;
        }
        Employee by = r.getRequestedBy();
        Employee decider = r.getDecidedBy();
        return new KitchenOrderItemResponse.Cancel(
                r.getId(),
                r.getStatus().name(),
                r.getReason(),
                r.getCreatedAt(),
                by == null ? null : by.getId(),
                by == null ? null : by.getFullName(),
                r.getDecidedAt(),
                decider == null ? null : decider.getId(),
                decider == null ? null : decider.getFullName());
    }

    private KitchenOrderResponse toResponse(
            Order o,
            List<OrderItem> items,
            Map<UUID, List<AuditLog>> logs,
            Map<UUID, ApprovalRequest> cancels) {
        var table = o.getSession().getTable();
        var priority =
                o.getPriorityAt() == null
                        ? null
                        : new KitchenOrderResponse.Priority(
                                o.getPriorityAt(),
                                o.getPriorityBy() == null
                                        ? null
                                        : o.getPriorityBy().getId().toString(),
                                o.getPriorityReason());
        return new KitchenOrderResponse(
                o.getId(),
                Values.code("O", o),
                o.getSession().getId(),
                table.getCode(),
                table.getArea().getName(),
                o.getSession().getGuestCount(),
                o.getWaiter().getId(),
                o.getRoundNumber(),
                o.getSubmittedAt(),
                priority,
                items.stream()
                        .map(
                                i ->
                                        toResponse(
                                                i,
                                                logs.getOrDefault(i.getId(), List.of()),
                                                cancels.get(i.getId())))
                        .toList());
    }

    private KitchenOrderItemResponse toResponse(
            OrderItem i, List<AuditLog> logs, ApprovalRequest cancel) {
        UUID chef = i.getChef() == null ? null : i.getChef().getId();

        AuditLog reject =
                logs.stream()
                        .filter(a -> "reject".equals(a.getAction()))
                        .reduce((first, second) -> second)
                        .orElse(null);
        return new KitchenOrderItemResponse(
                i.getId(),
                i.getOrder().getId(),
                i.getMenuItem().getId(),
                i.getItemName(),
                i.getQuantity(),
                i.getNote() == null ? "" : i.getNote(),
                i.getStatus(),
                i.getVersion(),
                i.getOrder().getSubmittedAt(),
                i.getStartedAt(),
                chef,
                i.getReadyAt(),
                chef,
                i.getServedAt(),
                i.getServedBy() == null ? null : i.getServedBy().getId(),
                reject == null ? null : reject.getCreatedAt(),
                reject == null || reject.getActor() == null ? null : reject.getActor().getId(),
                i.getRejectionReason(),
                logs.stream()
                        .map(
                                a ->
                                        new KitchenOrderItemResponse.History(
                                                a.getCreatedAt(),
                                                switch (a.getAction()) {
                                                    case "start" -> OrderItem.Status.PREPARING;
                                                    case "complete" -> OrderItem.Status.READY;
                                                    default -> OrderItem.Status.REJECTED;
                                                },
                                                a.getActor() == null ? null : a.getActor().getId(),
                                                a.getDescription()))
                        .toList(),
                cancel(cancel));
    }
}
