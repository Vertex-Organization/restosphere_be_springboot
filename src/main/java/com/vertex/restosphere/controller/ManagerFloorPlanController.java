package com.vertex.restosphere.controller;

import com.vertex.restosphere.config.OpenApiConfig;
import com.vertex.restosphere.dto.request.FloorPlanRequest;
import com.vertex.restosphere.dto.request.RestaurantImageRequest;
import com.vertex.restosphere.dto.response.FloorPlanResponse;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.FloorPlanService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Manager - Floor plan")
@RestController
@RequestMapping("/api/v1/manager/floor-plan")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@PreAuthorize("hasAnyRole('MANAGER')")
@RequiredArgsConstructor
public class ManagerFloorPlanController {

    private final FloorPlanService floorPlan;

    @GetMapping
    public FloorPlanResponse get(@AuthenticationPrincipal Jwt jwt) {
        return floorPlan.get(CurrentUserService.idOf(jwt));
    }

    /** One editor save: area regions, table placements, new and deleted tables. */
    @PutMapping
    public FloorPlanResponse save(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody FloorPlanRequest req) {
        return floorPlan.save(CurrentUserService.idOf(jwt), req);
    }

    @PostMapping("/image")
    public FloorPlanResponse uploadImage(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody RestaurantImageRequest req) {
        return floorPlan.uploadImage(CurrentUserService.idOf(jwt), req);
    }

    @DeleteMapping("/image")
    public FloorPlanResponse removeImage(@AuthenticationPrincipal Jwt jwt) {
        return floorPlan.removeImage(CurrentUserService.idOf(jwt));
    }
}
