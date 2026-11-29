package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotNull;

public record KitchenRejectItemRequest(@NotNull Long version, String reason) {}
