package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.dto.request.BannerRequest;
import com.vertex.restosphere.dto.request.ContentPageRequest;
import com.vertex.restosphere.dto.request.MenuItemMetaRequest;
import com.vertex.restosphere.dto.response.BannerResponse;
import com.vertex.restosphere.dto.response.ContentPageResponse;
import com.vertex.restosphere.dto.response.MenuItemMetaResponse;
import com.vertex.restosphere.entity.ContentPage;
import com.vertex.restosphere.entity.MenuItemMeta;
import com.vertex.restosphere.entity.StorefrontBanner;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.ContentPageRepository;
import com.vertex.restosphere.repository.MenuItemMetaRepository;
import com.vertex.restosphere.repository.MenuItemRepository;
import com.vertex.restosphere.repository.StorefrontBannerRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.StorefrontContentService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class StorefrontContentServiceImpl implements StorefrontContentService {

    private static final Pattern SLUG = Pattern.compile("^[a-z0-9]+(?:-[a-z0-9]+)*$");
    // In-site path or full http(s) URL; blocks javascript:, data: and protocol-relative links.
    private static final Pattern LINK =
            Pattern.compile("^/(?!/)\\S*$|^https?://[^\\s/]+\\S*$", Pattern.CASE_INSENSITIVE);

    private final StorefrontBannerRepository banners;
    private final ContentPageRepository pages;
    private final MenuItemMetaRepository metas;
    private final MenuItemRepository menuItems;
    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;

    @Override
    @Transactional(readOnly = true)
    public List<BannerResponse> publicBanners() {
        return banners.findByVisibleTrueOrderBySortOrderAscCreatedAtAsc().stream()
                .map(BannerResponse::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<BannerResponse> banners(UUID actorId) {
        currentUser.require(actorId, Role.MANAGER);
        return banners.findAllByOrderBySortOrderAscCreatedAtAsc().stream()
                .map(BannerResponse::from)
                .toList();
    }

    @Override
    public BannerResponse createBanner(UUID actorId, BannerRequest req) {
        restaurantLock.acquire();
        currentUser.require(actorId, Role.MANAGER);
        var b = new StorefrontBanner();
        fill(b, req);
        b.setSortOrder(banners.nextSortOrder());
        return BannerResponse.from(banners.save(b));
    }

    @Override
    public BannerResponse updateBanner(UUID actorId, UUID id, BannerRequest req) {
        restaurantLock.acquire();
        currentUser.require(actorId, Role.MANAGER);
        var b = banner(id);
        fill(b, req);
        return BannerResponse.from(b);
    }

    @Override
    public void moveBanner(UUID actorId, UUID id, int direction) {
        restaurantLock.acquire();
        currentUser.require(actorId, Role.MANAGER);
        if (direction != -1 && direction != 1)
            throw ApiException.badRequest("direction", "Hướng di chuyển chỉ là -1 hoặc 1.");
        var all = new ArrayList<>(banners.findAllByOrderBySortOrderAscCreatedAtAsc());
        int from = -1;
        for (int i = 0; i < all.size(); i++) if (all.get(i).getId().equals(id)) from = i;
        if (from < 0) throw ApiException.notFound("Banner");
        int to = from + direction;
        if (to < 0 || to >= all.size()) return;
        var moved = all.remove(from);
        all.add(to, moved);
        for (int i = 0; i < all.size(); i++) all.get(i).setSortOrder(i + 1);
    }

    @Override
    public void deleteBanner(UUID actorId, UUID id) {
        restaurantLock.acquire();
        currentUser.require(actorId, Role.MANAGER);
        banners.delete(banner(id));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContentPageResponse> publishedPages() {
        return pages.findByStatusOrderByTitle(ContentPage.Status.PUBLISHED).stream()
                .map(ContentPageResponse::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ContentPageResponse publishedPage(String slug) {
        return pages.findBySlugAndStatus(slug, ContentPage.Status.PUBLISHED)
                .map(ContentPageResponse::from)
                .orElseThrow(() -> ApiException.notFound("Page"));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContentPageResponse> pages(UUID actorId) {
        currentUser.require(actorId, Role.ADMIN);
        return pages.findAllByOrderByUpdatedAtDesc().stream()
                .map(ContentPageResponse::from)
                .toList();
    }

    @Override
    public ContentPageResponse createPage(UUID actorId, ContentPageRequest req) {
        restaurantLock.acquire();
        currentUser.require(actorId, Role.ADMIN);
        var slug = slug(req.slug());
        if (pages.existsBySlug(slug)) throw slugTaken();
        var p = new ContentPage();
        fill(p, req, slug);
        return ContentPageResponse.from(pages.saveAndFlush(p));
    }

    @Override
    public ContentPageResponse updatePage(UUID actorId, UUID id, ContentPageRequest req) {
        restaurantLock.acquire();
        currentUser.require(actorId, Role.ADMIN);
        var p = page(id);
        var slug = slug(req.slug());
        if (pages.existsBySlugAndIdNot(slug, id)) throw slugTaken();
        fill(p, req, slug);
        pages.flush();
        return ContentPageResponse.from(p);
    }

    @Override
    public ContentPageResponse setPageStatus(UUID actorId, UUID id, ContentPage.Status status) {
        restaurantLock.acquire();
        currentUser.require(actorId, Role.ADMIN);
        var p = page(id);
        p.setStatus(status);
        pages.flush();
        return ContentPageResponse.from(p);
    }

    @Override
    public void deletePage(UUID actorId, UUID id) {
        restaurantLock.acquire();
        currentUser.require(actorId, Role.ADMIN);
        var p = page(id);
        if (p.getStatus() != ContentPage.Status.ARCHIVED)
            throw ApiException.conflict("Chỉ xóa được trang đã lưu trữ.");
        pages.delete(p);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MenuItemMetaResponse> menuMeta() {
        return metas.findAll().stream().map(MenuItemMetaResponse::from).toList();
    }

    @Override
    public MenuItemMetaResponse setMenuMeta(
            UUID actorId, UUID menuItemId, MenuItemMetaRequest req) {
        restaurantLock.acquire();
        currentUser.require(actorId, Role.MANAGER);
        if (!menuItems.existsById(menuItemId)) throw ApiException.notFound("Menu item");
        var m = metas.findById(menuItemId).orElseGet(() -> newMeta(menuItemId));
        if (req.featured() != null) m.setFeatured(req.featured());
        if (req.hidden() != null) m.setHidden(req.hidden());
        return MenuItemMetaResponse.from(metas.save(m));
    }

    private static MenuItemMeta newMeta(UUID menuItemId) {
        var m = new MenuItemMeta();
        m.setMenuItemId(menuItemId);
        return m;
    }

    private static void fill(StorefrontBanner b, BannerRequest req) {
        var link = req.link().strip();
        if (!LINK.matcher(link).matches())
            throw ApiException.badRequest(
                    "link", "Nhập đường dẫn bắt đầu bằng / hoặc URL http(s) đầy đủ.");
        if (!req.imageUrl().strip().startsWith("https://")
                && !req.imageUrl().strip().startsWith("/"))
            throw ApiException.badRequest("imageUrl", "Đường dẫn ảnh phải là https hoặc nội bộ.");
        b.setTitle(req.title().strip());
        b.setDescription(req.description() == null ? "" : req.description());
        b.setImageUrl(req.imageUrl().strip());
        b.setLink(link);
        b.setVisible(req.visible());
    }

    private static void fill(ContentPage p, ContentPageRequest req, String slug) {
        p.setTitle(req.title().strip());
        p.setSlug(slug);
        p.setBody(req.body() == null ? "" : req.body());
        p.setStatus(req.status());
    }

    private static String slug(String raw) {
        var slug = raw.strip();
        if (!SLUG.matcher(slug).matches())
            throw ApiException.badRequest(
                    "slug", "Đường dẫn chỉ gồm chữ thường, số và dấu gạch ngang.");
        return slug;
    }

    private static ApiException slugTaken() {
        return ApiException.conflict("Đường dẫn này đã được trang khác sử dụng.");
    }

    private StorefrontBanner banner(UUID id) {
        return banners.findById(id).orElseThrow(() -> ApiException.notFound("Banner"));
    }

    private ContentPage page(UUID id) {
        return pages.findById(id).orElseThrow(() -> ApiException.notFound("Page"));
    }
}