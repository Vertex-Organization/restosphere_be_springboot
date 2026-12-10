package com.vertex.restosphere.dto.response;

/** Upcoming confirmed reservations that still have a live preorder line for one menu item. */
public record MenuPreorderImpactResponse(long reservations) {}
