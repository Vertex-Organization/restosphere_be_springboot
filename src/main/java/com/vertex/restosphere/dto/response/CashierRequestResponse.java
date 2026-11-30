package com.vertex.restosphere.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.vertex.restosphere.common.enums.DiscountMode;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.entity.ApprovalRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record CashierRequestResponse(
        UUID id,
        String code,
        ApprovalRequest.Type type,
        ApprovalRequest.Status status,
        UUID billId,
        String targetType,
        UUID targetId,
        BigDecimal amount,
        UUID paymentId,
        UUID itemId,
        Discount discount,
        String reason,
        UUID requestedBy,
        Instant requestedAt,
        UUID decidedBy,
        Instant decidedAt,
        String decisionNote,
        String payload) {
    public record Discount(DiscountMode mode, BigDecimal value, BigDecimal amount) {}

    public static CashierRequestResponse from(
            ApprovalRequest r, UUID billId, UUID paymentId, UUID itemId) {
        Discount discount =
                r.getDiscountValue() == null
                        ? null
                        : new Discount(r.getDiscountMode(), r.getDiscountValue(), r.getAmount());
        return new CashierRequestResponse(
                r.getId(),
                Values.code("R", r),
                r.getType(),
                r.getStatus(),
                billId,
                r.getTargetType(),
                r.getTargetId(),
                r.getAmount(),
                paymentId,
                itemId,
                discount,
                r.getReason(),
                r.getRequestedBy().getId(),
                r.getCreatedAt(),
                r.getDecidedBy() == null ? null : r.getDecidedBy().getId(),
                r.getDecidedAt(),
                r.getDecisionNote(),
                r.getPayload());
    }
}
