package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.dto.response.SessionChangeResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Order;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.ApprovalRequestRepository;
import com.vertex.restosphere.repository.OrderItemRepository;
import com.vertex.restosphere.repository.OrderRepository;
import com.vertex.restosphere.repository.PaymentRepository;
import com.vertex.restosphere.repository.RestaurantTableRepository;
import com.vertex.restosphere.repository.TableSessionRepository;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.ServiceWorkflow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TableChanges {

    /** {@code representative} is the session the waiter chose to show the group as, or null. */
    public record MergePlan(
            TableSession target, TableSession source, TableSession representative) {}

    public record SplitLine(OrderItem item, BigDecimal quantity) {}

    public record SplitPlan(
            TableSession from, RestaurantTable table, List<SplitLine> lines, int guestCount) {}

    private final BillingWorkflow billing;
    private final ServiceWorkflow events;
    private final TableSessionRepository sessions;
    private final RestaurantTableRepository tables;
    private final OrderRepository orders;
    private final OrderItemRepository orderItems;
    private final PaymentRepository payments;
    private final ApprovalRequestRepository approvals;

    public MergePlan checkMerge(Employee owner, UUID targetSessionId, UUID sourceSessionId) {
        return checkMerge(owner, targetSessionId, sourceSessionId, null);
    }

    public MergePlan checkMerge(
            Employee owner, UUID targetSessionId, UUID sourceSessionId, UUID representativeTableId) {
        if (targetSessionId.equals(sourceSessionId)) {
            throw ApiException.badRequest("Hãy chọn một bàn khác để ghép.");
        }
        TableSession target = find(targetSessionId);
        TableSession source = find(sourceSessionId);
        requireOwnSession(owner, target);
        requireOwnSession(owner, source);
        Bill keep = target.getBill();
        Bill voided = source.getBill();
        if (keep.getId().equals(voided.getId())) {
            throw ApiException.conflict("Hai bàn này đã dùng chung một hóa đơn.");
        }
        requireMergeable(keep);
        requireMergeable(voided);
        voided.getSessions().forEach(s -> requireOwnSession(owner, s));
        keep.getSessions().forEach(s -> requireOwnSession(owner, s));
        TableSession representative = null;
        if (representativeTableId != null) {
            representative =
                    java.util.stream.Stream.concat(
                                    keep.getSessions().stream(), voided.getSessions().stream())
                            .filter(s -> s.getTable().getId().equals(representativeTableId))
                            .findFirst()
                            .orElseThrow(
                                    () ->
                                            ApiException.badRequest(
                                                    "representativeTableId",
                                                    "Bàn đại diện phải là một bàn trong nhóm ghép."));
        }
        return new MergePlan(target, source, representative);
    }

    // A dish counts once it was sent to the kitchen and not dropped: that is money on the bill.
    private boolean hasBilledDish(Bill bill) {
        return bill.getSessions().stream()
                .anyMatch(
                        s ->
                                orderItems.findByOrderSessionId(s.getId()).stream()
                                        .anyMatch(i -> !OrderItem.NOT_BILLABLE.contains(i.getStatus())));
    }

    public SessionChangeResponse merge(MergePlan plan) {
        Bill keep = plan.target().getBill();
        Bill voided = plan.source().getBill();
        // The group is shown as the chosen table; otherwise as the table that already has
        // dishes, so the dishes need not move; otherwise as a table picked earlier; otherwise as
        // its first table.
        TableSession representative = plan.representative();
        if (representative == null && hasBilledDish(keep)) representative = keep.representative();
        if (representative == null && hasBilledDish(voided))
            representative = voided.representative();
        if (representative == null && keep.getRepresentativeSession() != null)
            representative = keep.representative();
        if (representative == null && voided.getRepresentativeSession() != null)
            representative = voided.representative();
        List<TableSession> moving = List.copyOf(voided.getSessions());
        moving.forEach(s -> s.setBill(keep));
        keep.getSessions().addAll(moving);
        voided.getSessions().clear();
        voided.setRepresentativeSession(null);
        voided.setStatus(Bill.Status.VOIDED);
        keep.setRepresentativeSession(
                representative == null ? keep.primarySession() : representative);
        moveCarts(keep);
        billing.recalculate(keep);
        // Waiters merge without approval; the cashier is told so the bill on the till follows.
        events.notify(
                Role.CASHIER,
                "TABLE_CHANGED",
                "Đã ghép bàn",
                "Bàn " + keep.tableCodes() + " · hóa đơn " + keep.getCode(),
                keep.getId().toString());
        return new SessionChangeResponse(plan.target().getId(), keep.getId(), keep.getCode());
    }

    /** Show the merged bill as another of its tables; unsent carts follow it. */
    public SessionChangeResponse changeRepresentative(
            Employee owner, UUID sessionId, UUID tableId) {
        TableSession session = find(sessionId);
        Bill bill = session.getBill();
        bill.getSessions().forEach(s -> requireOwnSession(owner, s, NOT_YOURS));
        if (bill.getStatus() != Bill.Status.OPEN) {
            throw ApiException.conflict("Hóa đơn " + bill.getCode() + " đã đóng.");
        }
        TableSession representative =
                bill.getSessions().stream()
                        .filter(s -> s.getTable().getId().equals(tableId))
                        .findFirst()
                        .orElseThrow(
                                () ->
                                        ApiException.badRequest(
                                                "tableId",
                                                "Bàn đại diện phải là một bàn trong nhóm ghép."));
        bill.setRepresentativeSession(representative);
        moveCarts(bill);
        return new SessionChangeResponse(representative.getId(), bill.getId(), bill.getCode());
    }

    /**
     * Dishes ordered for a merged bill wait in one cart per waiter on the representative table:
     * carts left on other tables of the group are folded into it.
     */
    private void moveCarts(Bill bill) {
        TableSession to = bill.representative();
        for (TableSession from : List.copyOf(bill.getSessions())) {
            if (from.getId().equals(to.getId())) continue;
            for (Order old : orders.findBySessionAndStatus(from, Order.Status.DRAFT)) {
                var cart =
                        orders.findBySessionAndWaiterAndStatus(
                                to, old.getWaiter(), Order.Status.DRAFT);
                if (cart.isEmpty()) {
                    old.setSession(to);
                    orders.flush();
                    continue;
                }
                orderItems.findByOrderIdIn(List.of(old.getId()))
                        .forEach(draft -> draft.setOrder(cart.get()));
                orderItems.flush();
                orders.delete(old);
                orders.flush();
            }
        }
    }

    private static final String NOT_YOURS = "Bạn chỉ được đổi bàn đại diện của bàn do mình phụ trách.";

    public SplitPlan checkSplit(
            Employee owner,
            UUID sessionId,
            UUID targetTableId,
            List<SplitItemRequest> items,
            int guestCount) {
        TableSession from = find(sessionId);
        requireOwnSession(owner, from);
        requireMergeable(from.getBill());
        RestaurantTable table =
                tables.findById(targetTableId).orElseThrow(() -> ApiException.notFound("Table"));
        if (table.getId().equals(from.getTable().getId())) {
            throw ApiException.badRequest("Hãy chọn một bàn trống khác để tách.");
        }
        requireVacant(table, "Bàn được chọn không trống.");
        List<SplitLine> lines = items == null ? List.of() : movableItems(from, items);
        if (guestCount < 1 || guestCount >= from.getGuestCount()) {
            throw ApiException.badRequest(
                    "guestCount",
                    "Số khách chuyển sang bàn mới phải từ 1 và nhỏ hơn số khách hiện tại của bàn ("
                            + from.getGuestCount()
                            + ").");
        }
        return new SplitPlan(from, table, lines, guestCount);
    }

    public SessionChangeResponse split(SplitPlan plan) {
        TableSession from = plan.from();
        Bill old = from.getBill();
        Bill bill = billing.open();
        TableSession session = new TableSession();
        session.setBill(bill);
        bill.getSessions().add(session);
        session.setTable(plan.table());
        session.setWaiter(from.getWaiter());
        session.setAcceptedAt(Instant.now());
        session.setGuestCount(plan.guestCount());
        from.setGuestCount(from.getGuestCount() - plan.guestCount());
        session.setStartedAt(Instant.now());
        sessions.save(session);

        if (!plan.lines().isEmpty()) {
            Order order = new Order();
            order.setSession(session);
            order.setWaiter(from.getWaiter());
            order.setStatus(Order.Status.SUBMITTED);
            order.setRoundNumber(1);
            order.setSubmittedAt(Instant.now());
            orders.save(order);
            plan.lines().forEach(line -> moveLine(line, order));
        }

        plan.table().setStatus(TableStatus.OCCUPIED);
        billing.recalculate(old);
        billing.recalculate(bill);
        events.notify(
                Role.CASHIER,
                "TABLE_CHANGED",
                "Đã tách bàn",
                "Bàn "
                        + from.getTable().getCode()
                        + " tách sang bàn "
                        + plan.table().getCode()
                        + " · hóa đơn mới "
                        + bill.getCode(),
                bill.getId().toString());
        return new SessionChangeResponse(session.getId(), bill.getId(), bill.getCode());
    }

    public SessionChangeResponse move(Employee owner, UUID sessionId, UUID targetTableId) {
        TableSession session =
                sessions.findById(sessionId).orElseThrow(() -> ApiException.notFound("Session"));
        if (session.getStatus() == TableSession.Status.CLOSED) {
            throw ApiException.conflict("Bàn đã đóng nên không đổi bàn được.");
        }
        requireOwnSession(owner, session, "Bạn chỉ được đổi bàn do mình phụ trách.");
        RestaurantTable table =
                tables.findById(targetTableId).orElseThrow(() -> ApiException.notFound("Table"));
        if (table.getId().equals(session.getTable().getId())) {
            throw ApiException.badRequest("Hãy chọn một bàn trống khác để đổi.");
        }
        requireVacant(table, "Bàn được chọn không trống.");
        RestaurantTable old = session.getTable();
        session.setTable(table);
        table.setStatus(TableStatus.OCCUPIED);
        old.setStatus(TableStatus.CLEANING);
        Bill bill = session.getBill();
        return new SessionChangeResponse(session.getId(), bill.getId(), bill.getCode());
    }

    private void requireVacant(RestaurantTable table, String message) {
        if (table.getStatus() != TableStatus.AVAILABLE
                || sessions.existsByTableIdAndStatusNot(
                        table.getId(), TableSession.Status.CLOSED)) {
            throw ApiException.conflict(message);
        }
    }

    private static void requireOwnSession(Employee user, TableSession session) {
        requireOwnSession(user, session, "Bạn chỉ được ghép hoặc tách bàn do mình phụ trách.");
    }

    private static void requireOwnSession(Employee user, TableSession session, String message) {
        if (user != null
                && user.getRole() == Role.WAITER
                && (session.getWaiter() == null
                        || !session.getWaiter().getId().equals(user.getId()))) {
            throw new ApiException(HttpStatus.FORBIDDEN, message);
        }
    }

    private TableSession find(UUID id) {
        TableSession s = sessions.findById(id).orElseThrow(() -> ApiException.notFound("Session"));
        if (s.getStatus() != TableSession.Status.OPEN || s.getGuestLeftAt() != null) {
            throw ApiException.conflict(
                    "Chỉ ghép hoặc tách được bàn đang phục vụ và chưa yêu cầu thanh toán.");
        }
        return s;
    }

    private List<SplitLine> movableItems(TableSession from, List<SplitItemRequest> items) {
        var ids = items.stream().map(SplitItemRequest::itemId).collect(Collectors.toSet());
        if (ids.size() != items.size()) {
            throw ApiException.badRequest("items", "Mỗi món chỉ được chọn một lần.");
        }
        // Dishes of a merged bill belong to the bill, not to one of its tables.
        var owned =
                from.getBill().getSessions().stream()
                        .flatMap(s -> orderItems.findByOrderSessionId(s.getId()).stream())
                        .collect(Collectors.toMap(OrderItem::getId, Function.identity()));
        return items.stream().map(req -> toLine(owned.get(req.itemId()), req)).toList();
    }

    private SplitLine toLine(OrderItem item, SplitItemRequest req) {
        if (item == null) {
            throw ApiException.badRequest("items", "Có món không thuộc hóa đơn của bàn đang tách.");
        }
        if (OrderItem.NOT_BILLABLE.contains(item.getStatus())) {
            throw ApiException.badRequest("items", "Chỉ tách được món đã gửi bếp và chưa bị hủy.");
        }
        if (req.quantity() == null) {
            return new SplitLine(item, item.getQuantity());
        }
        BigDecimal quantity = req.quantity();
        if (!Values.isWholeQuantity(quantity)) {
            throw ApiException.badRequest("items", Values.INVALID_QUANTITY);
        }
        if (quantity.compareTo(item.getQuantity()) > 0) {
            throw ApiException.badRequest(
                    "items", "Số lượng tách không được vượt quá số lượng của món.");
        }
        return new SplitLine(item, quantity);
    }

    private void moveLine(SplitLine line, Order target) {
        OrderItem item = line.item();
        if (line.quantity().compareTo(item.getQuantity()) == 0) {
            item.setOrder(target);
            return;
        }
        item.setQuantity(item.getQuantity().subtract(line.quantity()));
        orderItems.save(copyOf(item, target, line.quantity()));
    }

    private static OrderItem copyOf(OrderItem item, Order target, BigDecimal quantity) {
        var copy = new OrderItem();
        copy.setOrder(target);
        copy.setMenuItem(item.getMenuItem());
        copy.setItemName(item.getItemName());
        copy.setUnit(item.getUnit());
        copy.setUnitPrice(item.getUnitPrice());
        copy.setQuantity(quantity);
        copy.setStatus(item.getStatus());
        copy.setChef(item.getChef());
        copy.setStartedAt(item.getStartedAt());
        copy.setReadyAt(item.getReadyAt());
        copy.setServedAt(item.getServedAt());
        copy.setServedBy(item.getServedBy());
        copy.setNote(item.getNote());
        copy.setRejectionReason(item.getRejectionReason());
        return copy;
    }

    private void requireMergeable(Bill bill) {
        if (bill.getStatus() != Bill.Status.OPEN) {
            throw ApiException.conflict("Hóa đơn " + bill.getCode() + " đã đóng.");
        }
        if (bill.getDiscountValue() != null) {
            throw ApiException.conflict(
                    "Hóa đơn " + bill.getCode() + " đã áp dụng giảm giá nên không ghép/tách được.");
        }
        if (approvals.existsByTypeAndTargetIdAndStatus(
                ApprovalRequest.Type.DISCOUNT, bill.getId(), ApprovalRequest.Status.PENDING)) {
            throw ApiException.conflict(
                    "Hóa đơn " + bill.getCode() + " đang có yêu cầu giảm giá chờ duyệt.");
        }
        if (payments.existsByBillIdAndStatusAndReservationIsNull(
                bill.getId(), Payment.Status.COMPLETED)) {
            throw ApiException.conflict(
                    "Hóa đơn " + bill.getCode() + " đã có thanh toán nên không ghép/tách được.");
        }
        if (payments.existsByBillIdAndStatus(bill.getId(), Payment.Status.PENDING)) {
            throw ApiException.conflict(
                    "Hóa đơn " + bill.getCode() + " đang có mã QR payOS chờ thanh toán.");
        }
    }
}
