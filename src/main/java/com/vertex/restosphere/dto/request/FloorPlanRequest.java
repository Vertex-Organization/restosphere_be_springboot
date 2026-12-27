package com.vertex.restosphere.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * One save of the floor plan editor, applied all or nothing. Positions and sizes are percentages of
 * the floor image. Lists may be empty; tables and areas that are not listed stay as they are.
 */
public record FloorPlanRequest(
        @Valid List<AreaLayout> areas,
        @Valid List<TableLayout> tables,
        @Valid List<NewTable> created,
        List<UUID> deleted) {

    /** Area region (top-left and size) and name. */
    public record AreaLayout(
            @NotNull UUID id,
            @NotBlank @Size(max = 100) String name,
            @NotNull Double x,
            @NotNull Double y,
            @NotNull Double w,
            @NotNull Double h) {}

    /** Existing table: placement (center and size), area, code and seats. */
    public record TableLayout(
            @NotNull UUID id,
            @NotNull UUID areaId,
            @NotBlank @Size(max = 30) String code,
            @NotNull Integer seats,
            @NotNull Double x,
            @NotNull Double y,
            @NotNull Double w,
            @NotNull Double h,
            @NotNull Integer rotation,
            @NotBlank String shape) {}

    /** Table added from the editor palette. */
    public record NewTable(
            @NotNull UUID areaId,
            @NotBlank @Size(max = 30) String code,
            @NotNull Integer seats,
            @NotNull Double x,
            @NotNull Double y,
            @NotNull Double w,
            @NotNull Double h,
            @NotNull Integer rotation,
            @NotBlank String shape) {}
}
