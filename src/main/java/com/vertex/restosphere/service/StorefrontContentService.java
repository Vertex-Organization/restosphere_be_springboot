package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.BannerRequest;
import com.vertex.restosphere.dto.request.ContentPageRequest;
import com.vertex.restosphere.dto.request.MenuItemMetaRequest;
import com.vertex.restosphere.dto.response.BannerResponse;
import com.vertex.restosphere.dto.response.ContentPageResponse;
import com.vertex.restosphere.dto.response.MenuItemMetaResponse;
import com.vertex.restosphere.entity.ContentPage;
import java.util.List;
import java.util.UUID;

/** Banners, free-text pages and per-dish flags the public site reads and staff edit. */
public interface StorefrontContentService {

    List<BannerResponse> publicBanners();

    List<BannerResponse> banners(UUID actorId);

    BannerResponse createBanner(UUID actorId, BannerRequest req);

    BannerResponse updateBanner(UUID actorId, UUID id, BannerRequest req);

    void moveBanner(UUID actorId, UUID id, int direction);

    void deleteBanner(UUID actorId, UUID id);

    List<ContentPageResponse> publishedPages();

    ContentPageResponse publishedPage(String slug);

    List<ContentPageResponse> pages(UUID actorId);

    ContentPageResponse createPage(UUID actorId, ContentPageRequest req);

    ContentPageResponse updatePage(UUID actorId, UUID id, ContentPageRequest req);

    ContentPageResponse setPageStatus(UUID actorId, UUID id, ContentPage.Status status);

    void deletePage(UUID actorId, UUID id);

    List<MenuItemMetaResponse> menuMeta();

    MenuItemMetaResponse setMenuMeta(UUID actorId, UUID menuItemId, MenuItemMetaRequest req);
}