package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.entity.CashierShift;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CashierShiftResponse(
        UUID id,
        String code,
        UUID cashierId,
        String status,
        Instant openedAt,
        BigDecimal openingFloat,
        UUID scheduledShiftId,
        Instant closedAt,
        BigDecimal expectedCash,
        BigDecimal countedCash,
        String closingNote,
        /** Deposit surplus refunded in cash from this drawer; only filled while the shift is open. */
        BigDecimal cashRefunds) {
    public static CashierShiftResponse from(CashierShift s) {
        return from(s, null);
    }

    public static CashierShiftResponse from(CashierShift s, BigDecimal cashRefunds) {
        return new CashierShiftResponse(
                s.getId(),
                Values.code("S", s),
                s.getCashier().getId(),
                s.getClosedAt() == null ? "OPEN" : "CLOSED",
                s.getOpenedAt(),
                s.getOpeningCash(),
                s.getScheduledShift() == null ? null : s.getScheduledShift().getId(),
                s.getClosedAt(),
                s.getExpectedCash(),
                s.getCountedCash(),
                s.getNote(),
                cashRefunds);
    }
}
