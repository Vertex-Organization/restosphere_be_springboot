package com.vertex.restosphere.dto.response;

import java.math.BigDecimal;
import java.util.Map;

public record CashierConfigResponse(
        String restaurantName,
        String address,
        BigDecimal serviceChargeRate,
        BigDecimal taxRate,
        Map<String, Boolean> methods,
        Bank bank,
        // False while cashier shifts are turned off (app.cashier.shifts-enabled): hide the shift UI.
        boolean shiftsEnabled) {
    public record Bank(String bankName, String bin, String accountNumber, String accountName) {}
}
