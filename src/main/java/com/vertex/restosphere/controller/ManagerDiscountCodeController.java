package com.vertex.restosphere.controller;

import com.vertex.restosphere.config.OpenApiConfig;
import com.vertex.restosphere.dto.request.DiscountCodeActiveRequest;
import com.vertex.restosphere.dto.request.DiscountCodeCreateRequest;
import com.vertex.restosphere.dto.request.DiscountCodeUpdateRequest;
import com.vertex.restosphere.dto.response.DiscountCodeResponse;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.ManagerDiscountCodeService;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Manager - Discount codes")
@RestController
@RequestMapping("/api/v1/manager/discount-codes")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
@RequiredArgsConstructor
public class ManagerDiscountCodeController {
    private final ManagerDiscountCodeService service;

    @GetMapping
    public List<DiscountCodeResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return service.list(CurrentUserService.idOf(jwt));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DiscountCodeResponse create(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody DiscountCodeCreateRequest req) {
        return service.create(CurrentUserService.idOf(jwt), req);
    }

    @PutMapping("/{id}")
    public DiscountCodeResponse update(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Valid @RequestBody DiscountCodeUpdateRequest req) {
        return service.update(CurrentUserService.idOf(jwt), id, req);
    }

    @PatchMapping("/{id}/active")
    public DiscountCodeResponse setActive(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Valid @RequestBody DiscountCodeActiveRequest req) {
        return service.setActive(CurrentUserService.idOf(jwt), id, req.active());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.delete(CurrentUserService.idOf(jwt), id);
    }
}
