package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.RestaurantSettings;

public record ReservationRulesResponse(
        int bookingWindowDays,
        int depositRatePercent,
        int groupGuestThreshold,
        long groupDepositAmount) {
    public static ReservationRulesResponse from(RestaurantSettings s) {
        return new ReservationRulesResponse(
                s.getBookingWindowDays(),
                s.getDepositRatePercent(),
                s.getGroupGuestThreshold(),
                s.getGroupDepositAmount());
    }
}
