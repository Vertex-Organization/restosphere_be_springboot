package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.MenuCategory;
import com.vertex.restosphere.entity.MenuItem;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.ContentPageRepository;
import com.vertex.restosphere.repository.EmployeeRepository;
import com.vertex.restosphere.repository.MenuCategoryRepository;
import com.vertex.restosphere.repository.MenuItemMetaRepository;
import com.vertex.restosphere.repository.MenuItemRepository;
import com.vertex.restosphere.repository.RefreshTokenRepository;
import com.vertex.restosphere.repository.StorefrontBannerRepository;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** T22: banners, content pages and dish flags live on the server, not in the browser. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class StorefrontContentApiIntegrationTests {

    private static final String PASSWORD = "correct-horse-battery";
    private static final String MANAGE = "/api/v1/storefront/manage";
    private static final String PUBLIC = "/api/v1/storefront";

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository users;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired AuditLogRepository auditLogs;
    @Autowired StorefrontBannerRepository banners;
    @Autowired ContentPageRepository pages;
    @Autowired MenuItemMetaRepository metas;
    @Autowired MenuItemRepository items;
    @Autowired MenuCategoryRepository categories;
    @Autowired PasswordEncoder passwordEncoder;

    String manager;
    String admin;
    String waiter;
    MenuCategory category;
    MenuItem dish;

    @BeforeEach
    void setUp() throws Exception {
        cleanUsers();
        banners.deleteAll();
        pages.deleteAll();
        manager = bearer(save("sf-manager@restosphere.test", Role.MANAGER));
        admin = bearer(save("sf-admin@restosphere.test", Role.ADMIN));
        waiter = bearer(save("sf-waiter@restosphere.test", Role.WAITER));
        category = new MenuCategory();
        category.setName("SF " + System.nanoTime());
        category = categories.save(category);
        dish = new MenuItem();
        dish.setName("SF Mon");
        dish.setCategory(category);
        dish.setPrice(new BigDecimal("10000"));
        dish = items.save(dish);
    }

    @AfterEach
    void tearDown() {
        banners.deleteAll();
        pages.deleteAll();
        metas.deleteAll();
        items.delete(dish);
        categories.delete(category);
        cleanUsers();
    }

    void cleanUsers() {
        auditLogs.deleteAll();
        refreshTokens.deleteAll();
        users.deleteAll();
    }

    String save(String email, Role role) {
        var u = new Employee();
        u.setEmail(email);
        u.setPasswordHash(passwordEncoder.encode(PASSWORD));
        u.setFullName(role.name());
        u.setRole(role);
        users.save(u);
        return email;
    }

    String bearer(String email) throws Exception {
        String body =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\"%s\",\"password\":\"%s\"}"
                                                        .formatted(email, PASSWORD)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return "Bearer " + JsonPath.read(body, "$.accessToken");
    }

    ResultActions send(MockHttpServletRequestBuilder req, String token, String json)
            throws Exception {
        if (token != null) req = req.header(HttpHeaders.AUTHORIZATION, token);
        if (json != null) req = req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mockMvc.perform(req);
    }

    String body(ResultActions r) throws Exception {
        return r.andReturn().getResponse().getContentAsString();
    }

    static String banner(String title, String link, boolean visible) {
        return "{\"title\":\"%s\",\"description\":\"d\",\"imageUrl\":\"https://cdn.test/a.png\",\"link\":\"%s\",\"visible\":%s}"
                .formatted(title, link, visible);
    }

    static String page(String title, String slug, String status) {
        return "{\"title\":\"%s\",\"slug\":\"%s\",\"body\":\"Noi dung\",\"status\":\"%s\"}"
                .formatted(title, slug, status);
    }

    @Test
    void aBannerSavedByTheManagerIsSeenByAnyoneWithoutALogin() throws Exception {
        String id =
                JsonPath.read(
                        body(
                                send(post(MANAGE + "/banners"), manager, banner("Tet", "/menu", true))
                                        .andExpect(status().isCreated())),
                        "$.id");
        send(post(MANAGE + "/banners"), manager, banner("An", "/menu", false))
                .andExpect(status().isCreated());

        List<String> titles =
                JsonPath.read(
                        body(send(get(PUBLIC + "/banners"), null, null).andExpect(status().isOk())),
                        "$[*].title");

        assertThat(titles).containsExactly("Tet");
        List<String> all =
                JsonPath.read(
                        body(send(get(MANAGE + "/banners"), manager, null).andExpect(status().isOk())),
                        "$[*].title");
        assertThat(all).containsExactly("Tet", "An");
        assertThat(banners.findById(java.util.UUID.fromString(id))).isPresent();
    }

    @Test
    void bannersMoveToggleAndDeleteOnTheServer() throws Exception {
        String a = createBanner("A");
        String b = createBanner("B");
        createBanner("C");

        send(post(MANAGE + "/banners/" + b + "/move"), manager, "{\"direction\":-1}")
                .andExpect(status().isNoContent());
        assertThat(titles(send(get(MANAGE + "/banners"), manager, null))).containsExactly("B", "A", "C");

        send(put(MANAGE + "/banners/" + a), manager, banner("A", "/menu", false))
                .andExpect(status().isOk());
        assertThat(titles(send(get(PUBLIC + "/banners"), null, null))).containsExactly("B", "C");

        send(delete(MANAGE + "/banners/" + b), manager, null).andExpect(status().isNoContent());
        assertThat(titles(send(get(MANAGE + "/banners"), manager, null))).containsExactly("A", "C");
        send(post(MANAGE + "/banners/" + a + "/move"), manager, "{\"direction\":3}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void bannerLinksThatCouldRunScriptAreRefused() throws Exception {
        for (String link : List.of("javascript:alert(1)", "//evil.com/x", "data:text/html,x", "menu")) {
            send(post(MANAGE + "/banners"), manager, banner("X", link, true))
                    .andExpect(status().isBadRequest());
        }
        send(post(MANAGE + "/banners"), manager, banner("", "/menu", true))
                .andExpect(status().isBadRequest());
        assertThat(banners.count()).isZero();
    }

    @Test
    void onlyPublishedPagesAreReadableByTheGuestAndOnlyTheAdminEditsThem() throws Exception {
        send(post(MANAGE + "/pages"), admin, page("Ve chung toi", "ve-chung-toi", "PUBLISHED"))
                .andExpect(status().isCreated());
        send(post(MANAGE + "/pages"), admin, page("Nhap", "nhap", "DRAFT"))
                .andExpect(status().isCreated());

        assertThat(
                        JsonPath.<List<String>>read(
                                body(send(get(PUBLIC + "/pages"), null, null).andExpect(status().isOk())),
                                "$[*].slug"))
                .containsExactly("ve-chung-toi");
        send(get(PUBLIC + "/pages/ve-chung-toi"), null, null).andExpect(status().isOk());
        send(get(PUBLIC + "/pages/nhap"), null, null).andExpect(status().isNotFound());

        send(post(MANAGE + "/pages"), manager, page("X", "x", "DRAFT"))
                .andExpect(status().isForbidden());
        send(get(MANAGE + "/pages"), waiter, null).andExpect(status().isForbidden());
        send(get(MANAGE + "/pages"), null, null).andExpect(status().isUnauthorized());
    }

    @Test
    void slugMustBeValidAndUniqueAndOnlyArchivedPagesCanBeDeleted() throws Exception {
        String id =
                JsonPath.read(
                        body(
                                send(post(MANAGE + "/pages"), admin, page("A", "trang-a", "DRAFT"))
                                        .andExpect(status().isCreated())),
                        "$.id");
        send(post(MANAGE + "/pages"), admin, page("B", "trang-a", "DRAFT"))
                .andExpect(status().isConflict());
        send(post(MANAGE + "/pages"), admin, page("B", "Trang B", "DRAFT"))
                .andExpect(status().isBadRequest());
        send(put(MANAGE + "/pages/" + id), admin, page("A moi", "trang-a", "PUBLISHED"))
                .andExpect(status().isOk());

        send(delete(MANAGE + "/pages/" + id), admin, null).andExpect(status().isConflict());
        send(patch(MANAGE + "/pages/" + id + "/status"), admin, "{\"status\":\"ARCHIVED\"}")
                .andExpect(status().isOk());
        send(get(PUBLIC + "/pages/trang-a"), null, null).andExpect(status().isNotFound());
        send(delete(MANAGE + "/pages/" + id), admin, null).andExpect(status().isNoContent());
        assertThat(pages.count()).isZero();
    }

    @Test
    void dishFlagsAreStoredOnTheServerAndMergeWhatIsSent() throws Exception {
        String url = MANAGE + "/menu-meta/" + dish.getId();
        send(patch(url), manager, "{\"featured\":true}").andExpect(status().isOk());
        send(patch(url), manager, "{\"hidden\":true}").andExpect(status().isOk());

        String list = body(send(get(PUBLIC + "/menu-meta"), null, null).andExpect(status().isOk()));
        assertThat(
                        JsonPath.<List<Boolean>>read(
                                list, "$[?(@.menuItemId=='" + dish.getId() + "')].featured"))
                .containsExactly(true);
        assertThat(
                        JsonPath.<List<Boolean>>read(
                                list, "$[?(@.menuItemId=='" + dish.getId() + "')].hidden"))
                .containsExactly(true);

        send(patch(url), waiter, "{\"featured\":false}").andExpect(status().isForbidden());
        send(patch(MANAGE + "/menu-meta/" + java.util.UUID.randomUUID()), manager, "{\"hidden\":true}")
                .andExpect(status().isNotFound());
    }

    @Test
    void staffEndpointsRejectOtherRolesAndAnonymousCallers() throws Exception {
        send(post(MANAGE + "/banners"), waiter, banner("X", "/menu", true))
                .andExpect(status().isForbidden());
        send(post(MANAGE + "/banners"), admin, banner("X", "/menu", true))
                .andExpect(status().isForbidden());
        send(post(MANAGE + "/banners"), null, banner("X", "/menu", true))
                .andExpect(status().isUnauthorized());
        assertThat(banners.count()).isZero();
    }

    private String createBanner(String title) throws Exception {
        return JsonPath.read(
                body(
                        send(post(MANAGE + "/banners"), manager, banner(title, "/menu", true))
                                .andExpect(status().isCreated())),
                "$.id");
    }

    private List<String> titles(ResultActions r) throws Exception {
        return JsonPath.read(body(r.andExpect(status().isOk())), "$[*].title");
    }
}