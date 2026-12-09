package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record TablePositionRequest(
        @NotNull UUID areaId, @NotNull @Min(0) @Max(11) Integer floorSlot) {}
