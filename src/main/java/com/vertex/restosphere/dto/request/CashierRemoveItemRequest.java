package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CashierRemoveItemRequest(
        @NotNull Long billVersion, @NotBlank @Size(max = 500) String reason) {}
