package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.ClosedDay;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public record ClosedDayResponse(UUID id, LocalDate startDate, LocalDate endDate, String reason) {

    public static ClosedDayResponse from(ClosedDay d) {
        return new ClosedDayResponse(
                d.getId(), d.getStartDate(), d.getEndDate(), Objects.toString(d.getReason(), ""));
    }
}
