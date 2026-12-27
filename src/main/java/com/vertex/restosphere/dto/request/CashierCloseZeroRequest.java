package com.vertex.restosphere.dto.request;

/** {@code surplus} is required when the deposit is bigger than the bill: REFUND_CASH or VOLUNTARY. */
public record CashierCloseZeroRequest(String surplus) {}
