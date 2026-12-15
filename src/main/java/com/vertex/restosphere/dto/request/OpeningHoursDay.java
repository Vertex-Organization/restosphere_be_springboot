package com.vertex.restosphere.dto.request;

/**
 * One weekday of the admin's opening hours. dayOfWeek is ISO (1 = Monday, 7 = Sunday); times are
 * "HH:mm", close "24:00" allowed, a close at or before the open runs past midnight.
 */
public record OpeningHoursDay(int dayOfWeek, boolean open, String openTime, String closeTime) {}
