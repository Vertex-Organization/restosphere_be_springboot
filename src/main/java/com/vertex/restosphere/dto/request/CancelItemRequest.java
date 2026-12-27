package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.Size;

/** Reason is optional: a dish the kitchen has not started is taken back without one. */
public record CancelItemRequest(@Size(max = 1000) String reason) {}
