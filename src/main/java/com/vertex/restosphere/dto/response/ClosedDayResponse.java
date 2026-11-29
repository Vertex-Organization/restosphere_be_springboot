package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.ClosedDay;
import java.time.LocalDate;
import java.util.UUID;

public record ClosedDayResponse(UUID id, LocalDate day, String reason) {
    public static ClosedDayResponse from(ClosedDay d) {
        return new ClosedDayResponse(d.getId(), d.getDay(), d.getReason());
    }
}
