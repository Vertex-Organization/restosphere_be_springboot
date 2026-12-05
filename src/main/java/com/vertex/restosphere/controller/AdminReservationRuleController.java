package com.vertex.restosphere.controller;

import com.vertex.restosphere.config.OpenApiConfig;
import com.vertex.restosphere.dto.request.ReservationRulesRequest;
import com.vertex.restosphere.dto.response.ReservationRulesResponse;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.ReservationRuleService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Admin - Reservation rules")
@RestController
@RequestMapping("/api/v1/admin/settings")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminReservationRuleController {

    private final ReservationRuleService rules;

    @GetMapping("/reservation-rules")
    public ReservationRulesResponse rules(@AuthenticationPrincipal Jwt jwt) {
        return rules.get(CurrentUserService.idOf(jwt));
    }

    @PutMapping("/reservation-rules")
    public ReservationRulesResponse updateRules(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ReservationRulesRequest req) {
        return rules.update(CurrentUserService.idOf(jwt), req);
    }
}
