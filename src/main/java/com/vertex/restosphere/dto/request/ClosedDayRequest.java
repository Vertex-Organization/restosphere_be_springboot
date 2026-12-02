package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record ClosedDayRequest(
        @NotNull LocalDate startDate, LocalDate endDate, @Size(max = 150) String reason) {}
