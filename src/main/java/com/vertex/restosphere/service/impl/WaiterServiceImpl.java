package com.vertex.restosphere.service.impl;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.invalid;
import static com.vertex.restosphere.common.util.Values.number;
import static com.vertex.restosphere.common.util.Values.required;
import static com.vertex.restosphere.common.util.Values.text;
import static com.vertex.restosphere.common.util.Values.validateQuantity;

import com.vertex.restosphere.common.enums.MenuItemStatus;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.*;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.ServiceWorkflow;
import com.vertex.restosphere.service.WaiterService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class WaiterServiceImpl implements WaiterService {

    private static final Set<OrderItem.Status> NOT_SERVED_YET =
            EnumSet.of(
                    OrderItem.Status.DRAFT,
                    OrderItem.Status.SUBMITTED,
                    OrderItem.Status.PREPARING,
                    OrderItem.Status.READY);
    // Once the kitchen starts a dish only the kitchen can drop it (reject).
    private static final Set<OrderItem.Status> CANCELLABLE =
            EnumSet.of(OrderItem.Status.SUBMITTED);
    private static final int MAX_NOTE = 1000;
    private static final Map<String, String> PREORDER_REMOVAL_REASONS =
            Map.of("CUSTOMER_DROPPED", "Khách bỏ", "SOLD_OUT", "Hết món");

    private final WorkspaceStore db;
    private final OrderRepository orders;
    private final OrderItemRepository orderItems;
    private final ReservationItemRepository reservationItems;
    private final BillingWorkflow billing;
    private final ServiceWorkflow events;
    private final PendingTableChanges pendingChanges;

    @Override
    public void handle(String type, Map<String, Object> command, Employee waiter) {
        if (handleGroup(type, command, waiter)) return;
        UUID session = uuid(command, "sessionId");
        switch (type) {
            case "accept" -> accept(session, waiter);
            case "add-draft" -> addDraft(session, uuid(command, "menuItemId"), waiter);
            case "edit-draft" ->
                    editDraft(
                            session,
                            uuid(command, "draftId"),
                            number(command, "quantity"),
                            text(command, "note"),
                            waiter);
            case "remove-draft" ->
                    removeDraft(session, uuid(command, "draftId"), text(command, "reason"), waiter);
            case "submit" -> submit(session, waiter);
            case "serve" -> serve(session, uuid(command, "itemId"), waiter);
            case "request-cancel" ->
                    requestCancel(
                            session,
                            uuid(command, "itemId"),
                            required(command, "reason", MAX_NOTE),
                            waiter);
            case "request-priority" ->
                    requestPriority(
                            session,
                            uuid(command, "orderId"),
                            required(command, "reason", MAX_NOTE),
                            waiter);
            case "request-payment" -> requestPayment(session, waiter);
            case "withdraw-payment-request" -> withdrawPaymentRequest(session, waiter);
            case "clean" -> clean(session, isConfirmed(command), waiter);
            default -> throw invalid("Unsupported waiter command");
        }
    }

    private boolean handleGroup(String type, Map<String, Object> command, Employee waiter) {
        switch (type) {
            case "accept-tables" -> acceptTables(uuids(command, "sessionIds"), waiter);
            case "serve-items" -> serveItems(uuids(command, "itemIds"), waiter);
            case "clean-tables" ->
                    cleanTables(uuids(command, "sessionIds"), isConfirmed(command), waiter);
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    public void acceptTables(List<UUID> sessionIds, Employee waiter) {
        each(sessionIds, sessionId -> accept(sessionId, waiter));
    }

    @Override
    public void serveItems(List<UUID> itemIds, Employee waiter) {
        each(
                itemIds,
                itemId -> {
                    OrderItem item = db.get(OrderItem.class, itemId.toString());
                    serve(item.getOrder().getSession().getId(), itemId, waiter);
                });
    }

    @Override
    public void accept(UUID sessionId, Employee waiter) {
        TableSession session = db.get(TableSession.class, sessionId.toString());
        if (session.getStatus() != TableSession.Status.OPEN || session.getWaiter() != null) {
            throw ApiException.conflict("Session cannot be accepted");
        }
        Area area = waiter.getAssignedArea();
        if (area != null && !same(area, session.getTable().getArea())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Table is outside your assigned area");
        }
        boolean firstOfReservation = isFirstAccepted(session);
        session.setWaiter(waiter);
        session.setAcceptedAt(Instant.now());
        if (!firstOfReservation) return;
        for (ReservationItem preorder :
                reservationItems.findByReservation(session.getReservation())) {
            OrderItem line =
                    addToCart(
                            session,
                            waiter,
                            preorder.getMenuItem(),
                            preorder.getQuantity(),
                            preorder.getNote());
            line.setPreorder(preorder);
            line.setUnitPrice(preorder.getUnitPrice());
        }
    }

    // A group booking spans several tables; only the first accepted table carries the preorder.
    private boolean isFirstAccepted(TableSession session) {
        return session.getReservation() != null
                && db.query(
                                TableSession.class,
                                "from TableSession s where s.reservation=?1 and s.acceptedAt is"
                                        + " not null",
                                session.getReservation())
                        .isEmpty();
    }

    @Override
    public void addDraft(UUID sessionId, UUID menuItemId, Employee waiter) {
        TableSession session = orderingSession(sessionId);
        MenuItem menu = db.get(MenuItem.class, menuItemId.toString());
        requireAvailable(menu);
        addToCart(session, waiter, menu, BigDecimal.ONE, "");
    }

    @Override
    public void editDraft(
            UUID sessionId, UUID draftId, BigDecimal quantity, String note, Employee waiter) {
        TableSession session = orderingSession(sessionId);
        OrderItem draft = ownDraft(session, waiter, draftId);
        String cleanNote = note == null ? "" : note.trim();
        validateQuantity(quantity);
        if (cleanNote.length() > MAX_NOTE) throw invalid("Note too long");
        draft.setQuantity(quantity);
        draft.setNote(cleanNote);
    }

    @Override
    public void removeDraft(UUID sessionId, UUID draftId, String reason, Employee waiter) {
        TableSession session = orderingSession(sessionId);
        OrderItem draft = ownDraft(session, waiter, draftId);
        if (draft.getPreorder() != null) {
            String label = PREORDER_REMOVAL_REASONS.get(reason == null ? "" : reason);
            if (label == null) {
                throw ApiException.badRequest(
                        "reason", "Chọn lý do bỏ món đặt trước: khách bỏ hoặc hết món.");
            }
            events.audit(
                    waiter,
                    "remove-preorder",
                    draft.getPreorder().getId(),
                    "RESERVATION_ITEM",
                    label + ": " + draft.getMenuItem().getName());
        }
        orderItems.delete(draft);
    }

    @Override
    public void submit(UUID sessionId, Employee waiter) {
        TableSession session = orderingSession(sessionId);
        Order order =
                orders.findBySessionAndWaiterAndStatus(session, waiter, Order.Status.DRAFT)
                        .orElseThrow(() -> invalid("No draft items"));
        var cart = orderItems.findByOrderIdIn(List.of(order.getId()));
        if (cart.isEmpty()) throw invalid("No draft items");

        for (OrderItem item : cart) {
            MenuItem menu = item.getMenuItem();
            requireAvailable(menu);
            item.setItemName(menu.getName());
            item.setUnit(menu.getPriceUnit().getValue());
            item.setUnitPrice(
                    item.getPreorder() == null
                            ? menu.getPrice()
                            : item.getPreorder().getUnitPrice());
            item.setStatus(OrderItem.Status.SUBMITTED);
        }
        order.setRoundNumber(orders.findLastRoundNumber(session) + 1);
        order.setSubmittedAt(Instant.now());
        order.setStatus(Order.Status.SUBMITTED);
        billing.recalculate(billing.bill(session));
        events.notify(
                Role.KITCHEN, "NEW_ORDER", "New order", session.getTable().getCode(), id(order));
        recordAssist(session, waiter, "assist-submit", "đã gọi thêm món");
    }

    @Override
    public void serve(UUID sessionId, UUID itemId, Employee waiter) {
        // Any waiter may carry a ready dish out; servedBy records who did, even for another's table.
        TableSession session = db.get(TableSession.class, sessionId.toString());
        if (session.getStatus() == TableSession.Status.CLOSED)
            throw ApiException.conflict("Session is closed");
        OrderItem item = sessionItem(session, itemId);
        if (item.getStatus() != OrderItem.Status.READY)
            throw ApiException.conflict("Item is not ready");
        item.setStatus(OrderItem.Status.SERVED);
        item.setServedAt(Instant.now());
        item.setServedBy(waiter);
    }

    @Override
    public void requestCancel(UUID sessionId, UUID itemId, String reason, Employee waiter) {
        TableSession session = requireOrderingOpen(ownSession(sessionId, waiter));
        OrderItem item = sessionItem(session, itemId);
        if (!CANCELLABLE.contains(item.getStatus()))
            throw ApiException.conflict("Chỉ hủy được món bếp chưa làm.");
        item.setStatus(OrderItem.Status.CANCELLED);
        item.setRejectionReason(reason);
        billing.recalculate(billing.bill(session));
        events.notify(
                Role.KITCHEN,
                "ITEM_CANCELLED",
                "Món đã bị hủy",
                item.getItemName() + " · Bàn " + session.getTable().getCode(),
                id(item.getOrder()));
    }

    @Override
    public void requestPriority(UUID sessionId, UUID orderId, String reason, Employee waiter) {
        TableSession session = ownSession(sessionId, waiter);
        Order order = db.get(Order.class, orderId.toString());
        if (!same(order.getSession(), session)) throw invalid("Order belongs to another session");
        order.setPriorityAt(Instant.now());
        order.setPriorityBy(waiter);
        order.setPriorityReason(reason);
        events.notify(
                Role.KITCHEN,
                "PRIORITY",
                "Ưu tiên đơn · Bàn " + session.getTable().getCode(),
                reason,
                id(order));
    }

    @Override
    public void requestPayment(UUID sessionId, Employee waiter) {
        TableSession session = ownSession(sessionId, waiter);
        if (session.getStatus() != TableSession.Status.OPEN)
            throw ApiException.conflict("Payment already requested");
        Bill bill = billing.bill(session);
        requireNoHelperCart(bill, waiter);
        pendingChanges.requirePayable(
                bill.getSessions().stream()
                        .map(TableSession::getId)
                        .collect(java.util.stream.Collectors.toSet()));
        List<String> pendingTables =
                bill.getSessions().stream()
                        .filter(s -> orderItems.existsByOrderSessionAndStatusIn(s, NOT_SERVED_YET))
                        .map(s -> s.getTable().getCode())
                        .sorted()
                        .toList();
        if (!pendingTables.isEmpty()) {
            throw ApiException.conflict(
                    "Còn món chưa phục vụ ở bàn: "
                            + String.join(", ", pendingTables)
                            + ". Cần phục vụ hết món của mọi bàn trong hóa đơn.");
        }
        billing.recalculate(bill);
        if (bill.getTotal().signum() <= 0) throw ApiException.conflict("Bill has no payable items");

        session.setStatus(TableSession.Status.PAYMENT_REQUESTED);
        bill.setRequestedAt(Instant.now());
        events.notify(
                Role.CASHIER,
                "PAYMENT_REQUEST",
                "Payment requested",
                session.getTable().getCode(),
                id(bill));
    }

    @Override
    public void withdrawPaymentRequest(UUID sessionId, Employee waiter) {
        TableSession session = ownSession(sessionId, waiter);
        if (session.getStatus() != TableSession.Status.PAYMENT_REQUESTED)
            throw ApiException.conflict("Payment not requested");
        Bill bill = billing.bill(session);
        billing.editable(bill);

        session.setStatus(TableSession.Status.OPEN);
        bill.setRequestedAt(null);
        events.notify(
                Role.CASHIER,
                "PAYMENT_REQUEST_WITHDRAWN",
                "Payment request withdrawn",
                session.getTable().getCode(),
                id(bill));
    }

    @Override
    public void clean(UUID sessionId, boolean confirmed, Employee waiter) {
        TableSession session = staffedSession(sessionId);
        if (!confirmed
                || session.getStatus() != TableSession.Status.CLOSED
                || session.getTable().getStatus() != TableStatus.CLEANING
                || !db.query(
                                TableSession.class,
                                "from TableSession s where s.table=?1 and s.id<>?2"
                                        + " and (s.status<>?3 or s.startedAt>=?4)",
                                session.getTable(),
                                session.getId(),
                                TableSession.Status.CLOSED,
                                session.getStartedAt())
                        .isEmpty()) {
            throw ApiException.conflict("Table is not waiting to be cleaned");
        }
        if (session.getGuestLeftAt() == null) session.setGuestLeftAt(Instant.now());
        session.getTable().setStatus(TableStatus.AVAILABLE);
        events.notify(
                Role.RECEPTIONIST,
                "TABLE_READY",
                "Bàn " + session.getTable().getCode() + " đã sẵn sàng",
                "Đã dọn xong",
                id(session.getTable()));
        recordAssist(session, waiter, "assist-clean", "đã dọn bàn");
    }

    @Override
    public void cleanTables(List<UUID> sessionIds, boolean confirmed, Employee waiter) {
        each(sessionIds, sessionId -> clean(sessionId, confirmed, waiter));
    }

    // Any waiter may help a table that has an owner; the owner stays in charge of it.
    private TableSession staffedSession(UUID sessionId) {
        TableSession session = db.get(TableSession.class, sessionId.toString());
        if (session.getWaiter() == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Bàn chưa có người phụ trách.");
        }
        return session;
    }

    private void recordAssist(TableSession session, Employee helper, String action, String what) {
        Employee owner = session.getWaiter();
        if (same(owner, helper)) return;
        String text =
                "Bàn " + session.getTable().getCode() + " · " + helper.getFullName() + " " + what;
        events.audit(helper, action, session.getId(), "TABLE_SESSION", text);
        events.notify(owner, "TABLE", "Có người hỗ trợ bàn của bạn", text, id(session));
    }

    // A helper's unsent cart is invisible to the owner, so name it instead of a vague refusal.
    private void requireNoHelperCart(Bill bill, Employee waiter) {
        for (TableSession session : bill.getSessions()) {
            for (Order cart :
                    db.query(
                            Order.class,
                            "from Order o where o.session=?1 and o.status=?2 and o.waiter<>?3",
                            session,
                            Order.Status.DRAFT,
                            waiter)) {
                if (orderItems.findByOrderIdIn(List.of(cart.getId())).isEmpty()) continue;
                throw ApiException.conflict(
                        cart.getWaiter().getFullName()
                                + " còn món trong giỏ chưa gửi ở bàn "
                                + session.getTable().getCode()
                                + ".");
            }
        }
    }

    private TableSession ownedSession(UUID sessionId, Employee waiter) {
        TableSession session = db.get(TableSession.class, sessionId.toString());
        if (!same(session.getWaiter(), waiter)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Session belongs to another waiter");
        }
        return session;
    }

    private TableSession ownSession(UUID sessionId, Employee waiter) {
        TableSession session = ownedSession(sessionId, waiter);
        if (session.getStatus() == TableSession.Status.CLOSED)
            throw ApiException.conflict("Session is closed");
        return session;
    }

    private TableSession orderingSession(UUID sessionId) {
        return requireOrderingOpen(staffedSession(sessionId));
    }

    private TableSession requireOrderingOpen(TableSession session) {
        if (session.getStatus() != TableSession.Status.OPEN || session.getGuestLeftAt() != null) {
            throw ApiException.conflict("Ordering is closed");
        }
        billing.editable(billing.bill(session));
        return session;
    }

    private void requireAvailable(MenuItem menu) {
        if (menu.getStatus() != MenuItemStatus.AVAILABLE || !menu.getCategory().isVisible()) {
            throw ApiException.conflict(
                    "Món " + menu.getName() + " đã hết hoặc ngừng bán. Xóa món khỏi giỏ để gửi.");
        }
    }

    private OrderItem ownDraft(TableSession session, Employee waiter, UUID draftId) {
        OrderItem draft = db.get(OrderItem.class, draftId.toString());
        Order cart = draft.getOrder();
        if (draft.getStatus() != OrderItem.Status.DRAFT
                || !same(cart.getSession(), session)
                || !same(cart.getWaiter(), waiter)) {
            throw invalid("Draft does not belong to this session");
        }
        return draft;
    }

    private OrderItem sessionItem(TableSession session, UUID itemId) {
        OrderItem item = db.get(OrderItem.class, itemId.toString());
        if (!same(item.getOrder().getSession(), session))
            throw invalid("Item belongs to another session");
        return item;
    }

    private OrderItem addToCart(
            TableSession session,
            Employee waiter,
            MenuItem menu,
            BigDecimal quantity,
            String note) {
        Order cart =
                orders.findBySessionAndWaiterAndStatus(session, waiter, Order.Status.DRAFT)
                        .orElseGet(() -> newCart(session, waiter));
        OrderItem item = new OrderItem();
        item.setOrder(cart);
        item.setMenuItem(menu);
        item.setItemName(menu.getName());
        item.setUnit(menu.getPriceUnit().getValue());
        item.setUnitPrice(menu.getPrice());
        item.setQuantity(quantity);
        item.setNote(note);
        item.setStatus(OrderItem.Status.DRAFT);
        return orderItems.save(item);
    }

    private Order newCart(TableSession session, Employee waiter) {
        Order cart = new Order();
        cart.setSession(session);
        cart.setWaiter(waiter);
        return orders.save(cart);
    }

    private static UUID uuid(Map<String, Object> command, String key) {
        try {
            return UUID.fromString(required(command, key, 100));
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid " + key);
        }
    }

    private static void each(List<UUID> ids, Consumer<UUID> action) {
        if (ids.isEmpty()) throw invalid("Nothing selected");
        ids.stream().distinct().forEach(action);
    }

    private static List<UUID> uuids(Map<String, Object> command, String key) {
        if (!(command.get(key) instanceof List<?> values)) throw invalid("Invalid " + key);
        try {
            return values.stream().map(value -> UUID.fromString(String.valueOf(value))).toList();
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid " + key);
        }
    }

    private static boolean isConfirmed(Map<String, Object> command) {
        return Boolean.TRUE.equals(command.get("confirmed"));
    }

    private static boolean same(ImmutableEntity a, ImmutableEntity b) {
        return a != null && b != null && a.getId().equals(b.getId());
    }
}
