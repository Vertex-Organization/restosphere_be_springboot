package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.RestaurantSettings;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.EmployeeRepository;
import com.vertex.restosphere.repository.RefreshTokenRepository;
import com.vertex.restosphere.repository.RestaurantSettingsRepository;
import com.vertex.restosphere.service.ImageStorageService;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** The guest site reads the restaurant profile and the footer bubble images without logging in. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class StorefrontRestaurantApiIntegrationTests {

    private static final String ADMIN_EMAIL = "sr-admin@restosphere.test";
    private static final String PASSWORD = "correct-horse-battery";
    private static final String PUBLIC_URL = "/api/v1/storefront/restaurant";
    private static final String BUBBLES = "/api/v1/admin/restaurant/images/bubble";
    // Smallest valid PNG header: the image type detector only reads the signature.
    private static final String PNG =
            Base64.getEncoder()
                    .encodeToString(
                            new byte[] {
                                (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0
                            });

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository users;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired AuditLogRepository auditLogs;
    @Autowired RestaurantSettingsRepository settingsRepo;
    @Autowired PasswordEncoder passwordEncoder;
    @MockitoBean ImageStorageService imageStorage;

    RestaurantSettings original;
    final AtomicInteger uploads = new AtomicInteger();

    @BeforeEach
    void setUp() {
        cleanUsers();
        original =
                settingsRepo
                        .findBySingletonKey(1)
                        .orElseGet(
                                () -> {
                                    RestaurantSettings s = new RestaurantSettings();
                                    s.setName("RestoSphere");
                                    return settingsRepo.save(s);
                                });
        saveUser(ADMIN_EMAIL, Role.ADMIN);
        when(imageStorage.isEnabled()).thenReturn(true);
        when(imageStorage.uploadRestaurantImage(startsWith("bubble-"), any()))
                .thenAnswer(i -> "https://img.test/bubble-" + uploads.incrementAndGet() + ".png");
    }

    @AfterEach
    void tearDown() {
        RestaurantSettings s = settingsRepo.findBySingletonKey(1).orElseThrow();
        s.setName(original.getName());
        s.setPhone(original.getPhone());
        s.setInstagram(original.getInstagram());
        s.setOpeningHours(original.getOpeningHours());
        s.setLogoUrl(original.getLogoUrl());
        s.setBubbleImageUrls(original.getBubbleImageUrls());
        settingsRepo.save(s);
        cleanUsers();
    }

    void cleanUsers() {
        auditLogs.deleteAll();
        refreshTokens.deleteAll();
        users.deleteAll();
    }

    @Test
    void guestsReadTheProfileWithoutLoggingIn() throws Exception {
        RestaurantSettings s = settingsRepo.findBySingletonKey(1).orElseThrow();
        s.setName("The Sea's Crown");
        s.setPhone("0901234567");
        s.setInstagram("https://instagram.com/seascrown");
        s.setOpeningHours("10:00 - 22:00");
        s.setLogoUrl("https://img.test/logo.png");
        settingsRepo.save(s);

        mockMvc.perform(get(PUBLIC_URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("The Sea's Crown"))
                .andExpect(jsonPath("$.hotline").value("0901234567"))
                .andExpect(jsonPath("$.instagram").value("https://instagram.com/seascrown"))
                .andExpect(jsonPath("$.openingHours").value("10:00 - 22:00"))
                .andExpect(jsonPath("$.logoUrl").value("https://img.test/logo.png"))
                .andExpect(jsonPath("$.bubbleImageUrls").isArray());
    }

    @Test
    void adminAddsAndRemovesFooterBubbleImages() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        upload(token).andExpect(status().isOk());
        upload(token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bubbleImageUrls.length()").value(2))
                .andExpect(jsonPath("$.bubbleImageUrls[1]").value("https://img.test/bubble-2.png"));
        mockMvc.perform(get(PUBLIC_URL))
                .andExpect(jsonPath("$.bubbleImageUrls[0]").value("https://img.test/bubble-1.png"));

        mockMvc.perform(delete(BUBBLES + "/0").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bubbleImageUrls.length()").value(1))
                .andExpect(jsonPath("$.bubbleImageUrls[0]").value("https://img.test/bubble-2.png"));
        mockMvc.perform(delete(BUBBLES + "/5").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());
        assertThat(auditLogs.findAll()).hasSize(3);
    }

    @Test
    void atMostSixBubbleImages() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        for (int i = 0; i < 6; i++) upload(token).andExpect(status().isOk());
        upload(token).andExpect(status().isBadRequest());
        mockMvc.perform(get(PUBLIC_URL)).andExpect(jsonPath("$.bubbleImageUrls.length()").value(6));
    }

    @Test
    void onlyAdminsChangeBubbles() throws Exception {
        saveUser("sr-manager@restosphere.test", Role.MANAGER);
        mockMvc.perform(
                        post(BUBBLES)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer("sr-manager@restosphere.test"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(imageBody()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(BUBBLES).contentType(MediaType.APPLICATION_JSON).content(imageBody()))
                .andExpect(status().isUnauthorized());
    }

    private org.springframework.test.web.servlet.ResultActions upload(String token)
            throws Exception {
        return mockMvc.perform(
                post(BUBBLES)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(imageBody()));
    }

    private static String imageBody() {
        return "{\"contentType\":\"image/png\",\"data\":\"%s\"}".formatted(PNG);
    }

    private Employee saveUser(String email, Role role) {
        Employee u = new Employee();
        u.setEmail(email);
        u.setPasswordHash(passwordEncoder.encode(PASSWORD));
        u.setFullName(role.name());
        u.setRole(role);
        return users.save(u);
    }

    private String bearer(String email) throws Exception {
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
}
