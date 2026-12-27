package com.vertex.restosphere.controller;

import com.vertex.restosphere.dto.response.BannerResponse;
import com.vertex.restosphere.dto.response.ContentPageResponse;
import com.vertex.restosphere.dto.response.MenuItemMetaResponse;
import com.vertex.restosphere.dto.response.RestaurantProfileResponse;
import com.vertex.restosphere.service.AdminRestaurantService;
import com.vertex.restosphere.service.StorefrontContentService;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What the public site reads: visible banners, published pages and the per-dish flags. */
@Tag(name = "Storefront")
@RestController
@RequestMapping("/api/v1/storefront")
@RequiredArgsConstructor
public class StorefrontController {

    private final StorefrontContentService service;
    private final AdminRestaurantService restaurant;

    /** Name, contact, social links, opening hours, logo and footer bubbles for the guest site. */
    @GetMapping("/restaurant")
    public RestaurantProfileResponse restaurant() {
        return restaurant.publicProfile();
    }

    @GetMapping("/banners")
    public List<BannerResponse> banners() {
        return service.publicBanners();
    }

    @GetMapping("/pages")
    public List<ContentPageResponse> pages() {
        return service.publishedPages();
    }

    @GetMapping("/pages/{slug}")
    public ContentPageResponse page(@PathVariable String slug) {
        return service.publishedPage(slug);
    }

    @GetMapping("/menu-meta")
    public List<MenuItemMetaResponse> menuMeta() {
        return service.menuMeta();
    }
}
