package com.vertex.restosphere.mapper;

import static com.vertex.restosphere.common.util.Values.code;
import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;

import com.vertex.restosphere.entity.AuditLog;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Payment;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Hóa đơn và thanh toán dạng JSON cho các workspace. */
@Component
public class BillMapper {

    public Map<String, Object> toMap(Bill b, List<AuditLog> history) {
        return map(
                "id",
                id(b),
                "code",
                b.getCode(),
                "sessionId",
                id(b.primarySession()),
                "representativeSessionId",
                id(b.representative()),
                "representativeTableId",
                id(b.representative().getTable()),
                "tableCount",
                b.getSessions().size(),
                "status",
                status(b),
                "version",
                b.getVersion(),
                "createdAt",
                b.getCreatedAt(),
                "requestedAt",
                b.getRequestedAt(),
                "paidAt",
                b.getPaidAt(),
                "amount",
                b.getTotal(),
                "currentAmount",
                b.getTotal(),
                "requestedAmount",
                b.getRequestedAt() == null ? null : b.getTotal(),
                "discount",
                discount(b),
                "totals",
                map(
                        "subtotal",
                        b.getSubtotal(),
                        "discount",
                        b.getDiscount(),
                        "serviceCharge",
                        b.getServiceCharge(),
                        "tax",
                        b.getTaxAmount(),
                        "total",
                        b.getTotal()),
                "history",
                history.stream()
                        .map(
                                a ->
                                        map(
                                                "at",
                                                a.getCreatedAt(),
                                                "by",
                                                id(a.getActor()),
                                                "text",
                                                a.getDescription()))
                        .toList());
    }

    public Map<String, Object> toMap(Payment p) {
        return map(
                "id",
                id(p),
                "code",
                code("P", p),
                "billId",
                p.getBill() == null ? null : id(p.getBill()),
                "reservationId",
                p.getReservation() == null ? null : id(p.getReservation()),
                "shiftId",
                p.getCashierShift() == null ? null : id(p.getCashierShift()),
                "method",
                p.getMethod(),
                "status",
                p.getStatus() == Payment.Status.COMPLETED ? "SUCCEEDED" : p.getStatus().name(),
                "amount",
                p.getAmount(),
                "tendered",
                p.getTendered(),
                "change",
                p.getTendered() == null ? null : p.getTendered().subtract(p.getAmount()),
                "transferContent",
                p.getMethod() == Payment.Method.MANUAL_TRANSFER
                        ? "RS" + id(p).replace("-", "")
                        : null,
                "bankReference",
                p.getTransactionReference(),
                "proofImageUrl",
                p.getProofImageUrl(),
                "checkoutUrl",
                p.getCheckoutUrl(),
                "verifiedBy",
                id(p.getVerifiedBy()),
                "createdBy",
                id(p.getCreatedBy()),
                "createdAt",
                p.getCreatedAt(),
                "completedAt",
                p.getPaidAt());
    }

    private static String status(Bill b) {
        if (b.getStatus() == Bill.Status.PAID) {
            return "PAID";
        }
        return "UNPAID";
    }

    private static Map<String, Object> discount(Bill b) {
        if (b.getDiscountValue() == null) {
            return null;
        }
        return map(
                "mode",
                b.getDiscountMode(),
                "value",
                b.getDiscountValue(),
                "reason",
                b.getDiscountReason(),
                "appliedBy",
                id(b.getDiscountAppliedBy()),
                "appliedAt",
                b.getDiscountAppliedAt());
    }
}
