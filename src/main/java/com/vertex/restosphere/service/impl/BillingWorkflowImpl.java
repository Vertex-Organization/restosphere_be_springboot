package com.vertex.restosphere.service.impl;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.whole;

import com.vertex.restosphere.common.enums.DiscountMode;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.ServiceWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.*;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class BillingWorkflowImpl implements BillingWorkflow {
    /** Sent dishes the kitchen still has on its board. */
    private static final Set<OrderItem.Status> IN_KITCHEN =
            EnumSet.of(
                    OrderItem.Status.SUBMITTED,
                    OrderItem.Status.PREPARING,
                    OrderItem.Status.READY);

    private final WorkspaceStore db;
    private final PayosLinks links;
    private final ServiceWorkflow events;
    private final DiscountCodes discountCodes;
    private final PendingTableChanges pendingTableChanges;
    // Lazy: ReservationWorkflowImpl depends on this class, so a direct reference loops.
    private final org.springframework.beans.factory.ObjectProvider<
                    com.vertex.restosphere.service.ReservationWorkflow>
            reservations;

    @Override
    public Bill open() {
        var bill = new Bill();
        bill.setCode("B-" + UUID.randomUUID().toString().substring(28).toUpperCase());
        return db.save(bill);
    }

    @Override
    public Bill bill(TableSession session) {
        return session.getBill();
    }

    @Override
    public List<OrderItem> items(Bill bill) {
        return db.query(OrderItem.class, "from OrderItem i where i.order.session.bill=?1", bill);
    }

    @Override
    public void recalculate(Bill b) {
        if (b.getStatus() != Bill.Status.OPEN) return;
        var subtotal =
                items(b).stream()
                        .filter(i -> !OrderItem.NOT_BILLABLE.contains(i.getStatus()))
                        .map(i -> whole(i.getUnitPrice().multiply(i.getQuantity())))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal discount =
                b.getDiscountValue() == null
                        ? BigDecimal.ZERO
                        : b.getDiscountMode() == DiscountMode.PERCENT
                                ? whole(subtotal.multiply(b.getDiscountValue()).movePointLeft(2))
                                : b.getDiscountValue();
        discount = discount.min(subtotal);
        if (b.getDiscountMode() == DiscountMode.PERCENT
                && b.getDiscountCode() != null
                && b.getDiscountCode().getMaxDiscount() != null) {
            discount = discount.min(b.getDiscountCode().getMaxDiscount());
        }
        var settings = db.lock();
        var net = subtotal.subtract(discount);
        var service = whole(net.multiply(settings.getServiceChargeRate()).movePointLeft(2));
        var tax = whole(net.add(service).multiply(settings.getVatRate()).movePointLeft(2));
        b.setSubtotal(subtotal);
        b.setDiscount(discount);
        b.setServiceCharge(service);
        b.setTaxAmount(tax);
        b.setTotal(net.add(service).add(tax));
        cancelStaleLinks(b);
    }

    // A QR printed for an old amount must not stay payable: drop it so the cashier prints a new
    // one.
    private void cancelStaleLinks(Bill b) {
        var pending = pendingLinks(b);
        if (pending.isEmpty()) return;
        BigDecimal outstanding = outstanding(b);
        links.cancelAll(
                pending.stream().filter(p -> p.getAmount().compareTo(outstanding) != 0).toList(),
                "Hóa đơn thay đổi");
    }

    private List<Payment> pendingLinks(Bill b) {
        return db.query(
                Payment.class,
                "from Payment p where p.bill=?1 and p.method=?2 and p.status=?3",
                b,
                Payment.Method.PAYOS,
                Payment.Status.PENDING);
    }

    @Override
    public void cancelPayosLinks(Bill b, String reason) {
        links.cancelAll(pendingLinks(b), reason);
    }

    @Override
    public BigDecimal received(Bill b) {
        return counted(b).stream().map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Override
    public BigDecimal deposit(Bill b) {
        return counted(b).stream()
                .filter(p -> p.getReservation() != null)
                .map(Payment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Override
    public BigDecimal outstanding(Bill b) {
        return b.getTotal().subtract(received(b)).max(BigDecimal.ZERO);
    }

    @Override
    public BigDecimal depositRefund(Bill b) {
        return deposit(b).subtract(b.getTotal()).max(BigDecimal.ZERO);
    }

    private Collection<Payment> counted(Bill b) {
        Map<UUID, Payment> found = new LinkedHashMap<>();
        db.query(
                        Payment.class,
                        "from Payment p where p.bill=?1 and p.status=?2",
                        b,
                        Payment.Status.COMPLETED)
                .forEach(p -> found.put(p.getId(), p));
        Set<UUID> seen = new HashSet<>();
        for (var s : b.getSessions()) {
            var reservation = s.getReservation();
            if (reservation == null || !seen.add(reservation.getId())) continue;
            db
                    .query(
                            Payment.class,
                            "from Payment p where p.reservation=?1 and p.status=?2",
                            reservation,
                            Payment.Status.COMPLETED)
                    .stream()
                    .filter(
                            p ->
                                    p.getBill() == null
                                            || p.getBill().getId().equals(b.getId())
                                            || p.getBill().getStatus() == Bill.Status.VOIDED)
                    .forEach(p -> found.put(p.getId(), p));
        }
        return found.values();
    }

    @Override
    public void editable(Bill b) {
        if (b.getStatus() != Bill.Status.OPEN
                || !db.query(
                                Payment.class,
                                "from Payment p where p.bill=?1 and p.reservation is null and p.status=?2",
                                b,
                                Payment.Status.COMPLETED)
                        .isEmpty()) throw ApiException.conflict("Bill has payments or is closed");
    }

    @Override
    public void requireVersion(Bill b, long version) {
        if (version != b.getVersion())
            throw ApiException.conflict("Bill changed; refresh before retrying");
    }

    @Override
    public void notifyPaid(Bill b) {
        if (b.getStatus() != Bill.Status.PAID) return;
        String tables =
                b.getSessions().stream()
                        .map(s -> s.getTable().getCode())
                        .sorted()
                        .collect(java.util.stream.Collectors.joining(" + "));
        events.notify(
                Role.WAITER,
                "PAYMENT",
                "Đã nhận thanh toán",
                "Bàn " + tables + " · " + b.getCode(),
                b.primarySession().getId().toString());
    }

    @Override
    public void applyDiscount(
            Bill b, DiscountMode mode, BigDecimal value, String reason, Employee user) {
        b.setDiscountMode(mode);
        b.setDiscountValue(value);
        b.setDiscountReason(reason);
        b.setDiscountAppliedBy(user);
        b.setDiscountAppliedAt(Instant.now());
        b.setDiscountCode(null);
        b.setDiscountCustomer(null);
        recalculate(b);
    }

    @Override
    public void settle(Bill b) {
        if (received(b).compareTo(b.getTotal()) >= 0) {
            boolean wasOpen = b.getStatus() != Bill.Status.PAID;
            b.setStatus(Bill.Status.PAID);
            b.setPaidAt(Instant.now());
            discountCodes.redeem(b);
            closeSessions(b);
            if (wasOpen) tellManagerAboutSurplusDeposit(b);
        } else {
            b.setStatus(Bill.Status.OPEN);
            b.setPaidAt(null);
        }
    }

    // The deposit is never refunded automatically: the manager returns the surplus by hand.
    private void tellManagerAboutSurplusDeposit(Bill b) {
        var refund = depositRefund(b);
        if (refund.signum() <= 0) return;
        events.notify(
                Role.MANAGER,
                "DEPOSIT_REFUND_DUE",
                "Cọc dư cần hoàn",
                "Hóa đơn "
                        + b.getCode()
                        + ": cọc dư cần hoàn "
                        + String.format("%,d", refund.longValue()).replace(',', '.')
                        + "đ.",
                b.getId().toString());
    }

    // Payment closes every session of the bill at once; each table then waits to be cleaned.
    private void closeSessions(Bill b) {
        // A merge/split still waiting on these tables can never run once they are paid: end it
        // here so it does not sit in the queue forever (cash, payOS webhook and 0đ all pass by).
        Set<UUID> ids = new HashSet<>();
        for (var s : b.getSessions()) ids.add(s.getId());
        pendingTableChanges.expireFor(ids, PendingTableChanges.PAID_NOTE);
        var now = Instant.now();
        for (var s : b.getSessions()) {
            if (s.getStatus() == TableSession.Status.CLOSED) continue;
            s.setStatus(TableSession.Status.CLOSED);
            s.setEndedAt(now.isBefore(s.getStartedAt()) ? s.getStartedAt() : now);
            s.getTable().setStatus(TableStatus.CLEANING);
            completeReservationIfDone(s.getReservation());
        }
    }

    private void completeReservationIfDone(Reservation r) {
        if (r == null || r.getStatus() != Reservation.Status.SEATED) return;
        db.flush();
        boolean stillOpen =
                !db.query(
                                TableSession.class,
                                "from TableSession s where s.reservation=?1 and s.status<>?2",
                                r,
                                TableSession.Status.CLOSED)
                        .isEmpty();
        if (!stillOpen) r.setStatus(Reservation.Status.COMPLETED);
    }

    // Undo closeSessions after a voided payment; only possible while no one else took the tables.
    private void reopenSessions(Bill b) {
        for (var s : b.getSessions()) {
            if (s.getStatus() != TableSession.Status.CLOSED) continue;
            var table = s.getTable();
            boolean taken =
                    table.getStatus() != TableStatus.CLEANING
                            || !db.query(
                                            TableSession.class,
                                            "from TableSession o where o.table=?1 and o.status<>?2",
                                            table,
                                            TableSession.Status.CLOSED)
                                    .isEmpty();
            if (taken)
                throw ApiException.conflict(
                        "Không hủy được giao dịch: bàn đã dọn, hãy xử lý ngoài hệ thống và ghi chú"
                                + " khi đóng ca.");
        }
        for (var s : b.getSessions()) {
            if (s.getStatus() != TableSession.Status.CLOSED) continue;
            s.setStatus(TableSession.Status.OPEN);
            s.setEndedAt(null);
            s.setGuestLeftAt(null);
            s.getTable().setStatus(TableStatus.OCCUPIED);
            if (s.getReservation() != null
                    && s.getReservation().getStatus() == Reservation.Status.COMPLETED) {
                s.getReservation().setStatus(Reservation.Status.SEATED);
            }
        }
    }

    @Override
    public ApprovalRequest request(
            ApprovalRequest.Type type,
            String target,
            UUID targetId,
            BigDecimal amount,
            String reason,
            Employee user) {
        if (!db.query(
                        ApprovalRequest.class,
                        "from ApprovalRequest r where r.type=?1 and r.targetId=?2 and r.status=?3",
                        type,
                        targetId,
                        ApprovalRequest.Status.PENDING)
                .isEmpty()) throw ApiException.conflict("A request is already pending");
        var r = new ApprovalRequest();
        r.setType(type);
        r.setTargetType(target);
        r.setTargetId(targetId);
        r.setAmount(amount);
        r.setReason(reason);
        r.setRequestedBy(user);
        db.save(r);
        if (type != ApprovalRequest.Type.RESERVATION) {
            var n = new Notification();
            n.setAudienceRole(Role.MANAGER);
            n.setKind("APPROVAL");
            n.setTitle("Có yêu cầu phê duyệt mới");
            n.setBody(reason.length() > 1900 ? reason.substring(0, 1900) : reason);
            n.setPath(r.getId().toString());
            db.save(n);
        }
        return r;
    }

    @Override
    public void decide(UUID requestId, boolean approve, String reason, Employee user) {
        var r = db.get(ApprovalRequest.class, requestId.toString());
        if (r.getStatus() != ApprovalRequest.Status.PENDING)
            throw ApiException.conflict("Request already decided");
        if (r.getRequestedBy().equals(user))
            throw ApiException.conflict("Cannot approve your own request");
        if (approve
                && user.getRole() == Role.MANAGER
                && r.getType() != ApprovalRequest.Type.CANCEL_ITEM
                && r.getType() != ApprovalRequest.Type.RESERVATION
                && r.getAmount() != null
                && r.getAmount().compareTo(BigDecimal.valueOf(db.lock().getManagerApprovalLimit()))
                        > 0) throw ApiException.conflict("Approval exceeds manager limit");
        if (approve)
            switch (r.getType()) {
                case DISCOUNT -> {
                    var b = db.get(Bill.class, r.getTargetId().toString());
                    editable(b);
                    recalculate(b);
                    applyDiscount(
                            b, r.getDiscountMode(), r.getDiscountValue(), r.getReason(), user);
                    b.setApprovalRequest(r);
                }
                case CANCEL_ITEM, BILL_ADJUSTMENT -> {
                    var item = db.get(OrderItem.class, r.getTargetId().toString());
                    var b = bill(item.getOrder().getSession());
                    editable(b);
                    if (Set.of(
                                    OrderItem.Status.CANCELLED,
                                    OrderItem.Status.REJECTED,
                                    OrderItem.Status.VOIDED)
                            .contains(item.getStatus()))
                        throw ApiException.conflict("Line already removed");
                    boolean inKitchen = IN_KITCHEN.contains(item.getStatus());
                    item.setStatus(
                            r.getType() == ApprovalRequest.Type.CANCEL_ITEM
                                    ? OrderItem.Status.CANCELLED
                                    : OrderItem.Status.VOIDED);
                    item.setRejectionReason(r.getReason());
                    recalculate(b);
                    // A line removed while the kitchen still has it must leave the kitchen too.
                    if (r.getType() == ApprovalRequest.Type.CANCEL_ITEM || inKitchen)
                        notifyKitchen(
                                item,
                                "ITEM_CANCELLED",
                                inKitchen ? "Đã duyệt hủy món, dừng làm" : "Món đã bị hủy");
                }
                case PAYMENT_VOID -> {
                    var p = db.get(Payment.class, r.getTargetId().toString());
                    if (p.getStatus() != Payment.Status.COMPLETED
                            || p.getBill() == null
                            || p.getReservation() != null
                            || p.getCashierShift() == null
                            || p.getCashierShift().getClosedAt() != null)
                        throw ApiException.conflict("Payment can no longer be voided");
                    reopenSessions(p.getBill());
                    p.setStatus(Payment.Status.VOIDED);
                    p.getBill().setStatus(Bill.Status.OPEN);
                    p.getBill().setPaidAt(null);
                }
                case MENU_STATUS ->
                        db.get(MenuItem.class, r.getTargetId().toString())
                                .setStatus(r.getMenuStatus());
                case RESERVATION ->
                        reservations
                                .getObject()
                                .cancelApproved(
                                        db.get(Reservation.class, r.getTargetId().toString()),
                                        r.getReason(),
                                        user);
            }
        r.setStatus(approve ? ApprovalRequest.Status.APPROVED : ApprovalRequest.Status.REJECTED);
        r.setDecidedBy(user);
        r.setDecidedAt(Instant.now());
        r.setDecisionNote(reason);
        if (r.getType() == ApprovalRequest.Type.CANCEL_ITEM) {
            notifyCancelDecision(r, approve);
            var item = db.get(OrderItem.class, r.getTargetId().toString());
            if (!approve && IN_KITCHEN.contains(item.getStatus()))
                notifyKitchen(item, "CANCEL_ITEM_REJECTED", "Không hủy món, tiếp tục làm");
        }
        if (r.getType() == ApprovalRequest.Type.RESERVATION) notifyReservationDecision(r, approve);
    }

    private void notifyReservationDecision(ApprovalRequest r, boolean approved) {
        var reservation = db.get(Reservation.class, r.getTargetId().toString());
        var n = new Notification();
        n.setRecipient(r.getRequestedBy());
        n.setKind("REQUEST_DECIDED");
        n.setTitle(
                (approved ? "Quản lý đã duyệt hủy đặt bàn " : "Quản lý từ chối hủy đặt bàn ")
                        + reservation.getCode());
        n.setBody(r.getDecisionNote() == null ? "" : r.getDecisionNote());
        n.setPath(id(reservation));
        db.save(n);
    }

    private void notifyKitchen(OrderItem item, String kind, String title) {
        var k = new Notification();
        k.setAudienceRole(Role.KITCHEN);
        k.setKind(kind);
        k.setTitle(title);
        k.setBody(item.getItemName());
        k.setPath(item.getOrder().getId().toString());
        db.save(k);
    }

    private void notifyCancelDecision(ApprovalRequest r, boolean approved) {
        var item = db.get(OrderItem.class, r.getTargetId().toString());
        var n = new Notification();
        n.setRecipient(r.getRequestedBy());
        n.setKind("REQUEST_DECIDED");
        n.setTitle((approved ? "Đã duyệt hủy " : "Từ chối hủy ") + item.getItemName());
        n.setBody(r.getDecisionNote() == null ? "" : r.getDecisionNote());
        n.setPath(id(item.getOrder().getSession()));
        db.save(n);
    }
}
