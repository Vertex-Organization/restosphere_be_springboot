package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CancelItemRequest(@NotBlank @Size(max = 500) String reason) {}
