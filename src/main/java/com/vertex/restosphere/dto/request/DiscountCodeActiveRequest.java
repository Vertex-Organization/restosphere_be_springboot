package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotNull;

public record DiscountCodeActiveRequest(@NotNull Boolean active) {}
