package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotNull;

/** {@code direction} is -1 to move the banner up one place, 1 to move it down. */
public record BannerMoveRequest(@NotNull Integer direction) {}