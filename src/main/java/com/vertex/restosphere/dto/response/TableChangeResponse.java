package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.dto.request.TableChangeRequest;
import com.vertex.restosphere.entity.ApprovalRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TableChangeResponse(
        UUID id,
        String code,
        TableChangeRequest.Type type,
        ApprovalRequest.Status status,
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
