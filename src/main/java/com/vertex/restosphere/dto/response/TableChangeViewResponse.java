package com.vertex.restosphere.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Shape the manager and cashier web read; names are resolved here so the UI needs no extra calls.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TableChangeViewResponse(
        UUID id,
        String code,
        String type,
        String status,
        UUID sessionId,
        String tableName,
        UUID sourceSessionId,
        String sourceTableName,
        UUID targetTableId,
        String targetTableName,
        List<Item> items,
        Integer guestCount,
        String reason,
        Person requestedBy,
        Instant requestedAt,
        Person decidedBy,
        Instant decidedAt,
        String decisionNote) {
    public record Item(UUID itemId, String name, BigDecimal quantity) {}

    public record Person(UUID id, String name) {}
}
