package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.dto.request.OpeningHoursDay;
import com.vertex.restosphere.entity.RestaurantSettings;
import com.vertex.restosphere.service.impl.OpeningHours;
import java.util.List;
import java.util.Objects;

public record RestaurantProfileResponse(
        String name,
        String description,
        String address,
        String hotline,
        String email,
        String openingHours,
        String facebook,
        String instagram,
        String tiktok,
        String logoUrl,
        String coverUrl,
        List<String> bubbleImageUrls,
        // Monday first; empty when no hours are configured. Read from the old text when the admin
        // never saved the 7-day table.
        List<OpeningHoursDay> weeklyHours) {

    public static RestaurantProfileResponse from(RestaurantSettings s) {
        return new RestaurantProfileResponse(
                str(s.getName()),
                str(s.getDescription()),
                str(s.getAddress()),
                str(s.getPhone()),
                str(s.getEmail()),
                str(s.getOpeningHours()),
                str(s.getFacebook()),
                str(s.getInstagram()),
                str(s.getTiktok()),
                str(s.getLogoUrl()),
                str(s.getCoverUrl()),
                bubbles(s.getBubbleImageUrls()),
                OpeningHours.toResponse(OpeningHours.week(s)));
    }

    /** Stored one URL per line; blank lines are ignored. */
    public static List<String> bubbles(String stored) {
        if (stored == null || stored.isBlank()) return List.of();
        return stored.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }

    private static String str(String value) {
        return Objects.toString(value, "");
    }
}
