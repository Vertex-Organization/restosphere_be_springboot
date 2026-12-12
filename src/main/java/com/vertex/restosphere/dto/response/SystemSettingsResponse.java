package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.RestaurantSettings;
import java.math.BigDecimal;
import java.util.Objects;

public record SystemSettingsResponse(
        boolean onlineReservations,
        int tableHoldMinutes,
        int noShowMinutes,
        int bufferMinutes,
        int bookingWindowDays,
        Billing billing,
        String timezone,
        String currency,
        boolean emailNotifications,
        int preorderLeadMinutes,
        int earlyCheckInMinutes) {

    public record Billing(
            BigDecimal serviceChargePercent,
            BigDecimal vatPercent,
            String bankAccount,
            String bankName,
            String bankBin,
            String bankAccountName) {}

    public static SystemSettingsResponse from(RestaurantSettings s) {
        return new SystemSettingsResponse(
                s.isOnlineReservations(),
                s.getHoldMinutes(),
                s.getNoShowMinutes(),
                s.getBufferMinutes(),
                s.getBookingWindowDays(),
                new Billing(
                        s.getServiceChargeRate(),
                        s.getVatRate(),
                        str(s.getBankAccountNumber()),
                        str(s.getBankName()),
                        str(s.getBankBin()),
                        str(s.getBankAccountName())),
                str(s.getTimezone()),
                str(s.getCurrency()),
                s.isEmailNotifications(),
                s.getPreorderLeadMinutes(),
                s.getEarlyCheckInMinutes());
    }

    private static String str(String value) {
        return Objects.toString(value, "");
    }
}
