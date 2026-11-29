package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record ClosedDayRequest(
        @NotNull(message = "Vui lòng chọn ngày nghỉ.") LocalDate day,
        @Size(max = 255, message = "Lý do tối đa 255 ký tự.") String reason) {}
