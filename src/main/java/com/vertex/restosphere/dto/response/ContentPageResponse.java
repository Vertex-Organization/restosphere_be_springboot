package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.ContentPage;
import java.time.Instant;
import java.util.UUID;

public record ContentPageResponse(
        UUID id,
        String title,
        String slug,
        String body,
        ContentPage.Status status,
        Instant updatedAt) {

    public static ContentPageResponse from(ContentPage p) {
        return new ContentPageResponse(
                p.getId(), p.getTitle(), p.getSlug(), p.getBody(), p.getStatus(), p.getUpdatedAt());
    }
}