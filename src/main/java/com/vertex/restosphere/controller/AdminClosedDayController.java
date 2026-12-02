package com.vertex.restosphere.controller;

import com.vertex.restosphere.config.OpenApiConfig;
import com.vertex.restosphere.dto.request.ClosedDayRequest;
import com.vertex.restosphere.dto.response.ClosedDayResponse;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.ClosedDayService;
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

@Tag(name = "Admin - Closed days")
@RestController
@RequestMapping("/api/v1/admin/settings/closed-days")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminClosedDayController {

    private final ClosedDayService service;

    @GetMapping
    public List<ClosedDayResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return service.list(CurrentUserService.idOf(jwt));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ClosedDayResponse create(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ClosedDayRequest req) {
        return service.create(CurrentUserService.idOf(jwt), req);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.delete(CurrentUserService.idOf(jwt), id);
    }
}
