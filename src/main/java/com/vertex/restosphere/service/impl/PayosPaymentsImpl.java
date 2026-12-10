package com.vertex.restosphere.service.impl;

import static com.vertex.restosphere.common.util.Values.id;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.PaymentRepository;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.PayosGateway;
import com.vertex.restosphere.service.PayosPayments;
import com.vertex.restosphere.service.ReservationWorkflow;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.ServiceWorkflow;
import java.time.Instant;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class PayosPaymentsImpl implements PayosPayments {
    private static final String LATE_MARK = "payOS báo đã nhận tiền sau khi payment bị hủy";
    private static final Set<Reservation.Status> ALIVE =
            Set.of(Reservation.Status.PENDING, Reservation.Status.CONFIRMED);

    private final PaymentRepository payments;
    private final PayosGateway gateway;
    private final BillingWorkflow billing;
    private final ReservationWorkflow reservations;
    private final ServiceWorkflow events;
    private final RestaurantLock restaurantLock;
    private final org.springframework.transaction.support.TransactionTemplate transactions;

    @Override
    public Outcome handleWebhook(Object body) {
        var event = gateway.verifyWebhook(body);
        if (!event.success()) return Outcome.STILL_PENDING;
        return markPaid(event.orderCode(), event.amount(), event.reference());
    }

    @Override
    public Outcome simulatePaid(long orderCode) {
        if (!(gateway instanceof FakePayosGateway fake)) {
            throw ApiException.conflict("Chỉ giả lập được khi PAYOS_FAKE=true.");
        }
        var payment =
                payments.findByPayosOrderCode(orderCode)
                        .orElseThrow(() -> ApiException.notFound("Payment"));
        fake.markPaid(orderCode);
        return markPaid(orderCode, payment.getAmount().longValueExact(), "FAKE-" + orderCode);
    }

    @Override
    public Outcome markPaid(long orderCode, long amount, String reference) {
        restaurantLock.acquire();
        var found = payments.findByPayosOrderCode(orderCode);
        if (found.isEmpty()) return Outcome.UNKNOWN;
        Payment payment = found.get();
        return switch (payment.getStatus()) {
            case COMPLETED -> Outcome.ALREADY_COMPLETED;
            case PENDING -> complete(payment, amount, reference);
            default -> lateMoney(payment, amount, reference);
        };
    }

    @Override
    public Outcome refresh(Payment payment) {
        if (payment.getPayosOrderCode() == null) return Outcome.UNKNOWN;
        if (payment.getStatus() == Payment.Status.COMPLETED) return Outcome.ALREADY_COMPLETED;
        var info = gateway.status(payment.getPayosOrderCode());
        return switch (info.status()) {
            case PAID ->
                    markPaid(
                            payment.getPayosOrderCode(),
                            info.amountPaid(),
                            payment.getTransactionReference());
            case CANCELLED, EXPIRED, FAILED -> close(payment, info.status());
            case PENDING -> Outcome.STILL_PENDING;
        };
    }

    // Not transactional: the gateway is asked with no lock held (it can take seconds), and only the
    // short update of each answer takes the restaurant lock, so a slow payOS never freezes ordering.
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.SUPPORTS)
    public int reconcilePending() {
        var waiting = inTransaction(this::pendingLinks);
        int settled = 0;
        for (var link : waiting) {
            try {
                var info = gateway.status(link.orderCode());
                if (info.status() == PayosGateway.LinkStatus.PENDING) continue;
                if (inTransaction(() -> apply(link.paymentId(), info)) == Outcome.COMPLETED) settled++;
            } catch (RuntimeException e) {
                // One unreachable link must not stop the others; the next round retries it.
                log.warn("payOS reconcile failed for payment {}: {}", link.paymentId(), e.getMessage());
            }
        }
        return settled;
    }

    private record Waiting(java.util.UUID paymentId, long orderCode) {}

    // Skips everything when nothing waits: this runs every few seconds.
    private java.util.List<Waiting> pendingLinks() {
        if (!payments.existsByMethodAndStatus(Payment.Method.PAYOS, Payment.Status.PENDING))
            return java.util.List.of();
        return payments.findByMethodAndStatus(Payment.Method.PAYOS, Payment.Status.PENDING).stream()
                .filter(p -> p.getPayosOrderCode() != null)
                .map(p -> new Waiting(p.getId(), p.getPayosOrderCode()))
                .toList();
    }

    // The answer was read without the lock, so check again under it that the link still waits.
    private Outcome apply(java.util.UUID paymentId, PayosGateway.LinkInfo info) {
        restaurantLock.acquire();
        var payment = payments.findById(paymentId).orElse(null);
        if (payment == null || payment.getStatus() != Payment.Status.PENDING)
            return Outcome.STILL_PENDING;
        return switch (info.status()) {
            case PAID ->
                    markPaid(
                            payment.getPayosOrderCode(),
                            info.amountPaid(),
                            payment.getTransactionReference());
            case CANCELLED, EXPIRED, FAILED -> close(payment, info.status());
            case PENDING -> Outcome.STILL_PENDING;
        };
    }

    // Called from the scheduler there is no transaction, so each step gets its own short one; if a
    // caller already holds one (a test, or a request), that one is used as it is.
    private <T> T inTransaction(java.util.function.Supplier<T> work) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager
                .isActualTransactionActive()) return work.get();
        return transactions.execute(status -> work.get());
    }

    private Outcome complete(Payment payment, long amount, String reference) {
        if (payment.getAmount().longValueExact() != amount) {
            // Do not guess: a short or over payment needs a person to look at the bank statement.
            events.notify(
                    Role.MANAGER,
                    "PAYOS_AMOUNT_MISMATCH",
                    "Số tiền payOS không khớp",
                    "Mã đơn "
                            + payment.getPayosOrderCode()
                            + ": cần "
                            + payment.getAmount()
                            + ", nhận "
                            + amount
                            + ".",
                    id(payment));
            return Outcome.AMOUNT_MISMATCH;
        }
        payment.setStatus(Payment.Status.COMPLETED);
        payment.setPaidAt(Instant.now());
        if (reference != null
                && !reference.isBlank()
                && !payments.existsByTransactionReference(reference)) {
            payment.setTransactionReference(reference);
        }
        if (payment.getBill() != null) {
            billing.settle(payment.getBill());
            billing.notifyPaid(payment.getBill());
        }
        if (payment.getReservation() != null) depositPaid(payment.getReservation());
        return Outcome.COMPLETED;
    }

    private void depositPaid(Reservation reservation) {
        if (ALIVE.contains(reservation.getStatus())) {
            reservations.confirmAfterDeposit(reservation);
            return;
        }
        events.notify(
                Role.MANAGER,
                "LATE_DEPOSIT",
                "Cọc về cho đặt bàn đã đóng",
                reservation.getCode() + " · " + reservation.getCustomerName(),
                id(reservation));
    }

    // The link was cancelled on our side but the guest still paid: never revive the payment.
    private Outcome lateMoney(Payment payment, long amount, String reference) {
        String note = payment.getNote() == null ? "" : payment.getNote();
        if (!note.contains(LATE_MARK)) {
            payment.setNote(
                    (note.isEmpty() ? "" : note + " | ")
                            + LATE_MARK
                            + " ("
                            + amount
                            + (reference == null ? "" : ", " + reference)
                            + ").");
            events.notify(
                    Role.MANAGER,
                    "LATE_PAYMENT",
                    "Nhận tiền cho link payOS đã hủy",
                    "Mã đơn "
                            + payment.getPayosOrderCode()
                            + ", "
                            + amount
                            + " đ: hãy đối soát và xử lý thủ công.",
                    id(payment));
        }
        return Outcome.LATE_PAYMENT;
    }

    private Outcome close(Payment payment, PayosGateway.LinkStatus status) {
        if (payment.getStatus() == Payment.Status.PENDING) {
            payment.setStatus(
                    status == PayosGateway.LinkStatus.FAILED
                            ? Payment.Status.FAILED
                            : Payment.Status.CANCELLED);
        }
        return Outcome.CLOSED;
    }
}
