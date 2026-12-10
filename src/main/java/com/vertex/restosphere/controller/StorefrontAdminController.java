package com.vertex.restosphere.controller;

import com.vertex.restosphere.config.OpenApiConfig;
import com.vertex.restosphere.dto.request.BannerMoveRequest;
import com.vertex.restosphere.dto.request.BannerRequest;
import com.vertex.restosphere.dto.request.ContentPageRequest;
import com.vertex.restosphere.dto.request.ContentStatusRequest;
import com.vertex.restosphere.dto.request.MenuItemMetaRequest;
import com.vertex.restosphere.dto.response.BannerResponse;
import com.vertex.restosphere.dto.response.ContentPageResponse;
import com.vertex.restosphere.dto.response.MenuItemMetaResponse;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.StorefrontContentService;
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

/** Banners and dish flags belong to the manager; free-text pages to the admin. */
@Tag(name = "Storefront - Staff")
@RestController
@RequestMapping("/api/v1/storefront/manage")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class StorefrontAdminController {

    private final StorefrontContentService service;

    @GetMapping("/banners")
    @PreAuthorize("hasRole('MANAGER')")
    public List<BannerResponse> banners(@AuthenticationPrincipal Jwt jwt) {
        return service.banners(CurrentUserService.idOf(jwt));
    }

    @PostMapping("/banners")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('MANAGER')")
    public BannerResponse createBanner(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody BannerRequest req) {
        return service.createBanner(CurrentUserService.idOf(jwt), req);
    }

    @PutMapping("/banners/{id}")
    @PreAuthorize("hasRole('MANAGER')")
    public BannerResponse updateBanner(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Valid @RequestBody BannerRequest req) {
        return service.updateBanner(CurrentUserService.idOf(jwt), id, req);
    }

    @PostMapping("/banners/{id}/move")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('MANAGER')")
    public void moveBanner(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Valid @RequestBody BannerMoveRequest req) {
        service.moveBanner(CurrentUserService.idOf(jwt), id, req.direction());
    }

    @DeleteMapping("/banners/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('MANAGER')")
    public void deleteBanner(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.deleteBanner(CurrentUserService.idOf(jwt), id);
    }

    @GetMapping("/pages")
    @PreAuthorize("hasRole('ADMIN')")
    public List<ContentPageResponse> pages(@AuthenticationPrincipal Jwt jwt) {
        return service.pages(CurrentUserService.idOf(jwt));
    }

    @PostMapping("/pages")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public ContentPageResponse createPage(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ContentPageRequest req) {
        return service.createPage(CurrentUserService.idOf(jwt), req);
    }

    @PutMapping("/pages/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ContentPageResponse updatePage(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Valid @RequestBody ContentPageRequest req) {
        return service.updatePage(CurrentUserService.idOf(jwt), id, req);
    }

    @PatchMapping("/pages/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ContentPageResponse setPageStatus(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Valid @RequestBody ContentStatusRequest req) {
        return service.setPageStatus(CurrentUserService.idOf(jwt), id, req.status());
    }

    @DeleteMapping("/pages/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ADMIN')")
    public void deletePage(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.deletePage(CurrentUserService.idOf(jwt), id);
    }

    @PatchMapping("/menu-meta/{menuItemId}")
    @PreAuthorize("hasRole('MANAGER')")
    public MenuItemMetaResponse setMenuMeta(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID menuItemId,
            @RequestBody MenuItemMetaRequest req) {
        return service.setMenuMeta(CurrentUserService.idOf(jwt), menuItemId, req);
    }
}