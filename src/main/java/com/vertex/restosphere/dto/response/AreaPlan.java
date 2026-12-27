package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.Area;

/** Area region on the floor image, in percent of the image (top-left and size). */
public record AreaPlan(double x, double y, double w, double h) {

    /** Null while the area still uses its legacy zone frame. */
    public static AreaPlan of(Area a) {
        if (a.getPlanX() == null
                || a.getPlanY() == null
                || a.getPlanW() == null
                || a.getPlanH() == null) {
            return null;
        }
        return new AreaPlan(a.getPlanX(), a.getPlanY(), a.getPlanW(), a.getPlanH());
    }
}
