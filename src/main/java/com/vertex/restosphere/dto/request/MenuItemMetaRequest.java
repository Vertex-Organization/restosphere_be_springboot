package com.vertex.restosphere.dto.request;

/** Only the flags that are sent change; a missing flag keeps its stored value. */
public record MenuItemMetaRequest(Boolean featured, Boolean hidden) {}