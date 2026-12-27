package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.ReservationItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A confirmed booking whose preorder the kitchen cooks ahead; {@code cookFrom} = start - lead. */
public record KitchenPreorderResponse(
        UUID id,
        String code,
        String customer,
        int guests,
        List<String> tables,
        Instant startsAt,
        Instant cookFrom,
        List<Item> items) {
    public record Item(
            UUID id,
            UUID menuItemId,
            String name,
            BigDecimal quantity,
            String note,
            ReservationItem.Status status,
            long version,
            Instant startedAt,
            UUID startedBy,
            Instant readyAt,
            String rejectionReason) {}
}
