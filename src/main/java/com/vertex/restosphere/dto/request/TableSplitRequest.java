package com.vertex.restosphere.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record TableSplitRequest(
        @NotNull UUID targetTableId,
        @Min(1) int guestCount,
        @NotEmpty(message = "Hãy chọn ít nhất một món để tách.") List<@NotNull @Valid SplitItemRequest> items,
        @Size(max = 1000, message = "Lý do tối đa 1000 ký tự.") String reason) {}
