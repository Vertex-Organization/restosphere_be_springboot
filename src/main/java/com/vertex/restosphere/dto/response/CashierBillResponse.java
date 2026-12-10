package com.vertex.restosphere.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.vertex.restosphere.common.enums.DiscountMode;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.entity.Bill;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record CashierBillResponse(
        UUID id,
        String code,
        UUID sessionId,
        String status,
        long version,
        Instant createdAt,
        Instant requestedAt,
        Instant paidAt,
        BigDecimal amount,
        Discount discount,
        Totals totals,
        BigDecimal paid,
        BigDecimal remaining,
        BigDecimal deposit,
        BigDecimal outstanding,
        BigDecimal depositRefund,
        String depositSurplusMethod,
        String tableCode,
        String area,
        int guests,
        List<Event> history,
        List<CashierItemResponse> items,
        List<CashierPaymentResponse> payments) {
    public record Discount(
            DiscountMode mode,
            BigDecimal value,
            String reason,
            String appliedBy,
            Instant appliedAt,
            String code) {}

    public record Totals(
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal serviceCharge,
            BigDecimal tax,
            BigDecimal total) {}

    public record Event(Instant at, String by, String text) {}

    public static String statusOf(Bill b) {
        if (b.getStatus() == Bill.Status.PAID) {
            return "PAID";
        }
        return b.awaitingPayment() ? "PAYMENT_REQUESTED" : "UNPAID";
    }

    public static CashierBillResponse from(
            Bill b,
            BigDecimal paid,
            BigDecimal deposit,
            BigDecimal outstanding,
            BigDecimal depositRefund,
            List<Event> history,
            List<CashierItemResponse> items,
            List<CashierPaymentResponse> payments) {
        Discount discount =
                b.getDiscountValue() == null
                        ? null
                        : new Discount(
                                b.getDiscountMode(),
                                b.getDiscountValue(),
                                b.getDiscountReason(),
                                Values.id(b.getDiscountAppliedBy()),
                                b.getDiscountAppliedAt(),
                                b.getDiscountCode() == null ? null : b.getDiscountCode().getCode());
        var table = b.primarySession().getTable();
        return new CashierBillResponse(
                b.getId(),
                b.getCode(),
                b.primarySession().getId(),
                statusOf(b),
                b.getVersion(),
                b.getCreatedAt(),
                b.getRequestedAt(),
                b.getPaidAt(),
                b.getTotal(),
                discount,
                new Totals(
                        b.getSubtotal(),
                        b.getDiscount(),
                        b.getServiceCharge(),
                        b.getTaxAmount(),
                        b.getTotal()),
                paid,
                outstanding,
                deposit,
                outstanding,
                depositRefund,
                b.getDepositSurplusMethod() == null ? null : b.getDepositSurplusMethod().name(),
                b.tableCodes(),
                table.getArea().getName(),
                b.guestCount(),
                history,
                items,
                payments);
    }
}
