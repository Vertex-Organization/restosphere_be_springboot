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
import java.util.Comparator;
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

    // The waiter alone may cancel only a dish the kitchen has not started. Once it is cooking,
    // ready or served, a manager or cashier must approve; until then the dish stays as it is.
    private static final Set<OrderItem.Status> CANCELLABLE = EnumSet.of(OrderItem.Status.SUBMITTED);
    private static final int MAX_NOTE = 1000;
    // A dish note has to fit the kitchen ticket; the apps stop typing at the same length.
    static final int MAX_DISH_NOTE = 120;
    private static final Map<String, String> PREORDER_REMOVAL_REASONS =
            Map.of("CUSTOMER_DROPPED", "Khách bỏ", "SOLD_OUT", "Hết món");

    private final WorkspaceStore db;
    private final OrderRepository orders;
    private final OrderItemRepository orderItems;
    private final BillingWorkflow billing;
    private final ServiceWorkflow events;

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
                            session, uuid(command, "itemId"), text(command, "reason"), waiter);
            case "request-priority" ->
                    requestPriority(
                            session,
                            uuid(command, "orderId"),
                            required(command, "reason", MAX_NOTE),
                            waiter);
            case "clean" -> clean(session, isConfirmed(command), waiter);
            case "release-table" -> releaseEmpty(session, waiter);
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
        // Kept for older apps: refuse the whole list if any table is already taken, then let the
        // first table of a merged group take its siblings and skip those in the same list.
        each(sessionIds, sessionId -> requireWaiting(sessionId));
        each(
                sessionIds,
                sessionId -> {
                    if (db.get(TableSession.class, sessionId.toString()).getWaiter() == null) {
                        accept(sessionId, waiter);
                    }
                });
    }

    private void requireWaiting(UUID sessionId) {
        TableSession session = db.get(TableSession.class, sessionId.toString());
        if (session.getStatus() != TableSession.Status.OPEN || session.getWaiter() != null) {
            throw ApiException.conflict("Session cannot be accepted");
        }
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

    // One merged group is one bill and one waiter: taking any table takes every table still
    // waiting on the same bill, all at once. Any refused table refuses the whole group.
    @Override
    public void accept(UUID sessionId, Employee waiter) {
        TableSession session = db.get(TableSession.class, sessionId.toString());
        if (session.getStatus() != TableSession.Status.OPEN || session.getWaiter() != null) {
            throw ApiException.conflict("Session cannot be accepted");
        }
        List<TableSession> group =
                session.getBill().getSessions().stream()
                        .filter(
                                s ->
                                        s.getStatus() == TableSession.Status.OPEN
                                                && s.getWaiter() == null)
                        .toList();
        // The area is checked on the first table of the booking only; the others follow it.
        Area area = waiter.getAssignedArea();
        TableSession lead =
                session.getBill().getSessions().stream()
                        .min(Comparator.comparing(TableSession::getStartedAt))
                        .orElse(session);
        if (area != null && !same(area, lead.getTable().getArea())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Table is outside your assigned area");
        }
        Instant now = Instant.now();
        for (TableSession member : group) {
            member.setWaiter(waiter);
            member.setAcceptedAt(now);
            // Check-in already sent the preorder as round 1, filed under the receptionist
            // because an order needs a waiter; the waiter who takes the table now owns it.
            for (Order preorder :
                    db.query(
                            Order.class,
                            "from Order o where o.session=?1 and o.waiter.role=?2",
                            member,
                            Role.RECEPTIONIST)) preorder.setWaiter(waiter);
        }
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
        if (cleanNote.length() > MAX_DISH_NOTE)
            throw invalid("note", "Ghi chú món tối đa " + MAX_DISH_NOTE + " ký tự.");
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
                Role.KITCHEN,
                "NEW_ORDER",
                "New order",
                session.getBill().representativeCode(session),
                id(order));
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
        if (OrderItem.NOT_BILLABLE.contains(item.getStatus()))
            throw ApiException.conflict("Món đã bị hủy hoặc bỏ khỏi hóa đơn.");
        String table = session.getBill().representativeCode(session);
        if (withdrawable(item)) {
            withdraw(session, item, table, waiter);
            return;
        }
        reason = reason == null ? "" : reason.trim();
        if (reason.isEmpty()) throw invalid("reason", "Vui lòng nhập lý do hủy.");
        if (reason.length() > MAX_NOTE)
            throw invalid("reason", "Lý do hủy tối đa " + MAX_NOTE + " ký tự.");
        if (!CANCELLABLE.contains(item.getStatus())) {
            // The kitchen has started (or the guest has the dish): a manager or cashier decides.
            ApprovalRequest r =
                    billing.request(
                            ApprovalRequest.Type.CANCEL_ITEM,
                            "ORDER_ITEM",
                            item.getId(),
                            Values.whole(item.getUnitPrice().multiply(item.getQuantity())),
                            reason,
                            waiter);
            events.notify(
                    Role.CASHIER,
                    "CANCEL_ITEM_REQUEST",
                    "Yêu cầu hủy món",
                    item.getItemName() + " · Bàn " + table + " · " + reason,
                    id(r));
            if (item.getStatus() != OrderItem.Status.SERVED) {
                // The kitchen keeps cooking until the request is decided, but must know it may stop.
                events.notify(
                        Role.KITCHEN,
                        "CANCEL_ITEM_REQUEST",
                        "Phục vụ xin hủy món, chờ duyệt",
                        item.getItemName() + " · Bàn " + table + " · " + reason,
                        id(item.getOrder()));
            }
            return;
        }
        item.setStatus(OrderItem.Status.CANCELLED);
        item.setRejectionReason(reason);
        billing.recalculate(billing.bill(session));
        events.notify(
                Role.KITCHEN,
                "ITEM_CANCELLED",
                "Món đã bị hủy",
                item.getItemName() + " · Bàn " + table,
                id(item.getOrder()));
    }

    /**
     * The kitchen has not picked the dish up yet: the line is simply taken back, so it leaves the
     * guest's list, the kitchen board and the bill. A preorder line or one an incident points at
     * keeps the old rule so nothing it is tied to loses its target.
     */
    private boolean withdrawable(OrderItem item) {
        return item.getStatus() == OrderItem.Status.SUBMITTED
                && item.getStartedAt() == null
                && item.getPreorder() == null
                && db.query(Incident.class, "from Incident i where i.orderItem=?1", item).isEmpty();
    }

    private void withdraw(TableSession session, OrderItem item, String table, Employee waiter) {
        Order order = item.getOrder();
        String dish =
                item.getQuantity().stripTrailingZeros().toPlainString()
                        + " × "
                        + item.getItemName();
        // The row goes away; the audit log keeps who took back what, from which table and order.
        events.audit(
                waiter,
                "withdraw-item",
                order.getId(),
                "ORDER",
                "Hủy món bếp chưa làm: " + dish + " · Bàn " + table + " · món " + item.getId());
        orderItems.delete(item);
        billing.recalculate(billing.bill(session));
        events.notify(
                Role.KITCHEN,
                "ITEM_CANCELLED",
                "Món đã bị hủy",
                dish + " · Bàn " + table,
                id(order));
    }

    @Override
    public void requestPriority(UUID sessionId, UUID orderId, String reason, Employee waiter) {
        TableSession session = ownSession(sessionId, waiter);
        Order order = db.get(Order.class, orderId.toString());
        if (!same(order.getSession().getBill(), session.getBill()))
            throw invalid("Order belongs to another session");
        order.setPriorityAt(Instant.now());
        order.setPriorityBy(waiter);
        order.setPriorityReason(reason);
        events.notify(
                Role.KITCHEN,
                "PRIORITY",
                "Ưu tiên đơn · Bàn " + session.getBill().representativeCode(session),
                reason,
                id(order));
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

    // Guests sat down and left without ordering: there is nothing to pay, so the waiter frees the
    // table. Anything with a dish or money on it goes to the cashier instead.
    @Override
    public void releaseEmpty(UUID sessionId, Employee waiter) {
        TableSession session = ownSession(sessionId, waiter);
        Bill bill = billing.bill(session);
        if (bill.getStatus() != Bill.Status.OPEN) {
            throw ApiException.conflict("Chỉ hủy được bàn có hóa đơn đang mở.");
        }
        // A merged group is one bill: guests who leave without ordering free every table of it.
        List<TableSession> group =
                bill.getSessions().stream()
                        .filter(s -> s.getStatus() != TableSession.Status.CLOSED)
                        .toList();
        if (group.stream().anyMatch(s -> !same(s.getWaiter(), waiter))) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN, "Nhóm bàn ghép có bàn do phục vụ khác phụ trách.");
        }
        boolean hasDishes =
                !db.query(
                                OrderItem.class,
                                "from OrderItem i where i.order.session.bill=?1 and i.status not in ?2",
                                bill,
                                OrderItem.NOT_BILLABLE)
                        .isEmpty();
        if (hasDishes) {
            throw ApiException.conflict(
                    "Bàn đã có món, không hủy được. Thu ngân sẽ đóng hóa đơn khi khách thanh toán.");
        }
        if (billing.deposit(bill).signum() > 0
                || !db.query(
                                Payment.class,
                                "from Payment p where p.bill=?1 and p.status in ?2",
                                bill,
                                EnumSet.of(Payment.Status.PENDING, Payment.Status.COMPLETED))
                        .isEmpty()) {
            throw ApiException.conflict("Bàn đã có tiền cọc hoặc thanh toán, hãy chuyển thu ngân xử lý.");
        }
        if (!db.query(
                        ApprovalRequest.class,
                        "from ApprovalRequest r where r.type in ?1 and r.status=?2 and r.targetId in ?3",
                        PendingTableChanges.TYPES,
                        ApprovalRequest.Status.PENDING,
                        group.stream().map(TableSession::getId).toList())
                .isEmpty()) {
            throw ApiException.conflict("Bàn đang có yêu cầu ghép/tách chờ duyệt.");
        }
        Instant now = Instant.now();
        bill.setStatus(Bill.Status.VOIDED);
        for (TableSession member : group) {
            member.setStatus(TableSession.Status.CLOSED);
            member.setEndedAt(now.isBefore(member.getStartedAt()) ? member.getStartedAt() : now);
            if (member.getGuestLeftAt() == null) member.setGuestLeftAt(now);
            member.getTable().setStatus(TableStatus.AVAILABLE);
            Reservation reservation = member.getReservation();
            if (reservation != null && reservation.getStatus() == Reservation.Status.SEATED) {
                reservation.setStatus(Reservation.Status.COMPLETED);
            }
            events.notify(
                    Role.RECEPTIONIST,
                    "TABLE_READY",
                    "Bàn " + member.getTable().getCode() + " đã sẵn sàng",
                    "Khách về không gọi món, phục vụ đã hủy bàn",
                    id(member.getTable()));
        }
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

    // Dishes of a merged bill belong to the bill: whichever table the waiter opened, the cart and
    // the sent rounds go on the representative table.
    private TableSession orderingSession(UUID sessionId) {
        TableSession session = staffedSession(sessionId);
        TableSession representative = session.getBill().orderingSession(session);
        return requireOrderingOpen(
                same(representative, session) ? session : staffedSession(representative.getId()));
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
        if (!same(item.getOrder().getSession().getBill(), session.getBill()))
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
