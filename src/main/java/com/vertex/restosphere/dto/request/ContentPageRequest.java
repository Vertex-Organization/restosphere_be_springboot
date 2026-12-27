package com.vertex.restosphere.dto.request;

import com.vertex.restosphere.entity.ContentPage;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ContentPageRequest(
        @NotBlank @Size(max = 120) String title,
        @NotBlank @Size(max = 80) String slug,
        @Size(max = 20000) String body,
        @NotNull ContentPage.Status status) {}