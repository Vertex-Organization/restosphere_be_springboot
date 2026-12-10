package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.FloorPlanRequest;
import com.vertex.restosphere.dto.request.RestaurantImageRequest;
import com.vertex.restosphere.dto.response.FloorPlanResponse;
import java.util.UUID;

public interface FloorPlanService {

    FloorPlanResponse get(UUID actorId);

    /** Saves one editor session in a single transaction. */
    FloorPlanResponse save(UUID actorId, FloorPlanRequest request);

    FloorPlanResponse uploadImage(UUID actorId, RestaurantImageRequest request);

    FloorPlanResponse removeImage(UUID actorId);
}
