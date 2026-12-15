package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.OrderItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record KitchenOrderItemResponse(
        UUID id,
        UUID orderId,
        UUID menuItemId,
        String name,
        BigDecimal quantity,
        String note,
        OrderItem.Status status,
        long version,
        Instant submittedAt,
        Instant startedAt,
        UUID startedBy,
        Instant readyAt,
        UUID readyBy,
        Instant servedAt,
        UUID servedBy,
        Instant rejectedAt,
        UUID rejectedBy,
        String rejectionReason,
        List<History> history,
        Cancel cancel) {
    public record History(Instant at, OrderItem.Status status, UUID by, String note) {}

    /**
     * A waiter's request to cancel this dish. PENDING: the dish stays on the board (shown as a
     * warning) until a manager or cashier decides; APPROVED: the dish was cancelled. Names are sent
     * because the kitchen's staff list does not hold managers and cashiers.
     */
    public record Cancel(
            UUID requestId,
            String status,
            String reason,
            Instant requestedAt,
            UUID requestedBy,
            String requestedByName,
            Instant decidedAt,
            UUID decidedBy,
            String decidedByName) {}
}
