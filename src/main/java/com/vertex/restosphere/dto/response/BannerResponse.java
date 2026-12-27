package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.StorefrontBanner;
import java.util.UUID;

public record BannerResponse(
        UUID id,
        String title,
        String description,
        String imageUrl,
        String link,
        boolean visible) {

    public static BannerResponse from(StorefrontBanner b) {
        return new BannerResponse(
                b.getId(),
                b.getTitle(),
                b.getDescription(),
                b.getImageUrl(),
                b.getLink(),
                b.isVisible());
    }
}