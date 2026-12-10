package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record BannerRequest(
        @NotBlank @Size(max = 80) String title,
        @Size(max = 500) String description,
        @NotBlank @Size(max = 500) String imageUrl,
        @NotBlank @Size(max = 500) String link,
        boolean visible) {}