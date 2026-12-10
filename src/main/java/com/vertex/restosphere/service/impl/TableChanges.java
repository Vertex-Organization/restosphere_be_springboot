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

    public record MergePlan(TableSession target, TableSession source) {}

    public record SplitLine(OrderItem item, BigDecimal quantity) {}

    public record SplitPlan(
            TableSession from, RestaurantTable table, List<SplitLine> lines, int guestCount) {}

    private final BillingWorkflow billing;
    private final TableSessionRepository sessions;
    private final RestaurantTableRepository tables;
    private final OrderRepository orders;
    private final OrderItemRepository orderItems;
    private final PaymentRepository payments;
    private final ApprovalRequestRepository approvals;

    public MergePlan checkMerge(Employee owner, UUID targetSessionId, UUID sourceSessionId) {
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
        return new MergePlan(target, source);
    }

    // A dish counts once it was sent to the kitchen and not dropped: that is money on the bill.
    private boolean hasBilledDish(Bill bill) {
        return bill.getSessions().stream()
                .anyMatch(
                        s ->
                                orderItems.findByOrderSessionId(s.getId()).stream()
                                        .anyMatch(i -> !OrderItem.NOT_BILLABLE.contains(i.getStatus())));
    }

    /** Merge needs approval only when both bills already carry dishes (two bills with money). */
    public boolean needsApproval(MergePlan plan) {
        return hasBilledDish(plan.target().getBill()) && hasBilledDish(plan.source().getBill());
    }

    /** Split needs approval only when the table being split already carries dishes. */
    public boolean needsApproval(SplitPlan plan) {
        return hasBilledDish(plan.from().getBill());
    }

    public SessionChangeResponse merge(MergePlan plan) {
        Bill keep = plan.target().getBill();
        Bill voided = plan.source().getBill();
        List<TableSession> moving = List.copyOf(voided.getSessions());
        moving.forEach(s -> s.setBill(keep));
        keep.getSessions().addAll(moving);
        voided.getSessions().clear();
        voided.setStatus(Bill.Status.VOIDED);
        billing.recalculate(keep);
        return new SessionChangeResponse(plan.target().getId(), keep.getId(), keep.getCode());
    }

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
        var owned =
                orderItems.findByOrderSessionId(from.getId()).stream()
                        .collect(Collectors.toMap(OrderItem::getId, Function.identity()));
        return items.stream().map(req -> toLine(owned.get(req.itemId()), req)).toList();
    }

    private SplitLine toLine(OrderItem item, SplitItemRequest req) {
        if (item == null) {
            throw ApiException.badRequest("items", "Có món không thuộc bàn đang tách.");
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
