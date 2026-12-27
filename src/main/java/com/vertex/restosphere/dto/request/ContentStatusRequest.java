package com.vertex.restosphere.dto.request;

import com.vertex.restosphere.entity.ContentPage;
import jakarta.validation.constraints.NotNull;

public record ContentStatusRequest(@NotNull ContentPage.Status status) {}