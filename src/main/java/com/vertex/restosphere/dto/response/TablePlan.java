package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.RestaurantTable;

/** Table placement on the floor image, in percent of the image (center and size). */
public record TablePlan(double x, double y, double w, double h, int rotation, String shape) {

    /** Null while the table still uses its legacy zone slot. */
    public static TablePlan of(RestaurantTable t) {
        if (t.getPlanX() == null
                || t.getPlanY() == null
                || t.getPlanW() == null
                || t.getPlanH() == null) {
            return null;
        }
        return new TablePlan(
                t.getPlanX(),
                t.getPlanY(),
                t.getPlanW(),
                t.getPlanH(),
                t.getPlanRotation() == null ? 0 : t.getPlanRotation(),
                t.getPlanShape() == null ? "RECT" : t.getPlanShape());
    }
}
