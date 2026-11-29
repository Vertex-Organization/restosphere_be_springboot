package com.vertex.restosphere.controller;

import com.vertex.restosphere.config.OpenApiConfig;
import com.vertex.restosphere.dto.request.ClosedDayRequest;
import com.vertex.restosphere.dto.request.ReservationRulesRequest;
import com.vertex.restosphere.dto.response.ClosedDayResponse;
import com.vertex.restosphere.dto.response.ReservationRulesResponse;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.ClosedDayService;
import com.vertex.restosphere.service.ReservationRuleService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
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
    private final ClosedDayService closedDays;

    @GetMapping("/reservation-rules")
    public ReservationRulesResponse rules(@AuthenticationPrincipal Jwt jwt) {
        return rules.get(CurrentUserService.idOf(jwt));
    }

    @PutMapping("/reservation-rules")
    public ReservationRulesResponse updateRules(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ReservationRulesRequest req) {
        return rules.update(CurrentUserService.idOf(jwt), req);
    }

    @GetMapping("/closed-days")
    public List<ClosedDayResponse> closedDays(@AuthenticationPrincipal Jwt jwt) {
        return closedDays.list(CurrentUserService.idOf(jwt));
    }

    @PostMapping("/closed-days")
    @ResponseStatus(HttpStatus.CREATED)
    public ClosedDayResponse addClosedDay(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ClosedDayRequest req) {
        return closedDays.create(CurrentUserService.idOf(jwt), req);
    }

    @DeleteMapping("/closed-days/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteClosedDay(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        closedDays.delete(CurrentUserService.idOf(jwt), id);
    }
}
