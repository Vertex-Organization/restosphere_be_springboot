package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import tools.jackson.databind.json.JsonMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class AdminRestaurantApiIntegrationTests {

    private static final String ADMIN_EMAIL = "a3-admin@restosphere.test";
    private static final String PASSWORD = "correct-horse-battery";
    private static final String URL = "/api/v1/admin/restaurant";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository users;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired AuditLogRepository auditLogs;
    @Autowired RestaurantSettingsRepository settingsRepo;
    @Autowired PasswordEncoder passwordEncoder;

    Employee admin;
    RestaurantSettings original;

    @BeforeEach
    void setUp() {
        cleanUsers();
        // restaurant_settings chi co 1 dong dung chung: luu lai de khoi phuc sau moi test.
        original =
                settingsRepo
                        .findBySingletonKey(1)
                        .orElseGet(
                                () -> {
                                    RestaurantSettings s = new RestaurantSettings();
                                    s.setName("RestoSphere");
                                    return settingsRepo.save(s);
                                });
        admin = saveUser(ADMIN_EMAIL, Role.ADMIN);
    }

    @AfterEach
    void tearDown() {
        RestaurantSettings s = settingsRepo.findBySingletonKey(1).orElseThrow();
        s.setName(original.getName());
        s.setDescription(original.getDescription());
        s.setAddress(original.getAddress());
        s.setPhone(original.getPhone());
        s.setEmail(original.getEmail());
        s.setOpeningHours(original.getOpeningHours());
        s.setWeeklyHours(original.getWeeklyHours());
        s.setFacebook(original.getFacebook());
        s.setInstagram(original.getInstagram());
        s.setTiktok(original.getTiktok());
        s.setLogoUrl(original.getLogoUrl());
        s.setCoverUrl(original.getCoverUrl());
        s.setBubbleImageUrls(original.getBubbleImageUrls());
        settingsRepo.save(s);
        cleanUsers();
    }

    void cleanUsers() {
        // audit_logs va refresh_tokens tham chieu users nen xoa truoc.
        auditLogs.deleteAll();
        refreshTokens.deleteAll();
        users.deleteAll();
    }

    @Test
    void adminGetsAllFieldsWithoutNulls() throws Exception {
        String body =
                mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, bearer(ADMIN_EMAIL)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        Map<String, Object> json = JsonPath.read(body, "$");
        assertThat(json)
                .containsOnlyKeys(
                        "name",
                        "description",
                        "address",
                        "hotline",
                        "email",
                        "openingHours",
                        "facebook",
                        "instagram",
                        "tiktok",
                        "logoUrl",
                        "coverUrl",
                        "bubbleImageUrls",
                        "weeklyHours");
        assertThat(json.values()).doesNotContainNull();
    }

    @Test
    void updateSavesChangesAuditsOnceAndOldWorkspaceSeesNewName() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        Map<String, String> body = profile();
        body.put("name", "  The Sea's Crown  ");
        body.put("hotline", "0901234567");
        body.put("facebook", "https://facebook.com/seascrown");

        putProfile(token, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("The Sea's Crown"));
        mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.name").value("The Sea's Crown"))
                .andExpect(jsonPath("$.hotline").value("0901234567"))
                .andExpect(jsonPath("$.facebook").value("https://facebook.com/seascrown"));
        assertThat(auditLogs.findAll())
                .singleElement()
                .satisfies(
                        a -> {
                            assertThat(a.getAction()).isEqualTo("RESTAURANT_UPDATED");
                            assertThat(a.getTargetType()).isEqualTo("SETTINGS");
                            assertThat(a.getTargetId()).isEqualTo(original.getId());
                            assertThat(a.getDescription())
                                    .isEqualTo(
                                            "Restaurant profile updated: name, hotline, facebook");
                        });

        // Gui lai dung du lieu cu: khong ghi them log.
        putProfile(token, body).andExpect(status().isOk());
        assertThat(auditLogs.count()).isEqualTo(1);

        // API workspace cu doc cung bang nen thay ten moi.
        saveUser("a3-cashier@restosphere.test", Role.CASHIER);
        mockMvc.perform(
                        get("/api/v1/workspaces/cashier")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer("a3-cashier@restosphere.test")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.config.restaurantName").value("The Sea's Crown"));
    }

    @Test
    void blankHotlineIsStoredAsNullAndReturnedAsEmpty() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        Map<String, String> body = profile();
        body.put("hotline", "0901234567");
        putProfile(token, body).andExpect(status().isOk());

        body.put("hotline", "  ");
        putProfile(token, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hotline").value(""));
        assertThat(settingsRepo.findBySingletonKey(1).orElseThrow().getPhone()).isNull();
    }

    @Test
    void invalidInputIsRejectedAndNothingChanges() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        String before =
                mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, token))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        Map<String, String[]> cases =
                Map.of(
                        "name", new String[] {"A", "x".repeat(151)},
                        "email", new String[] {"not-an-email"},
                        "facebook", new String[] {"http://facebook.com/x"},
                        "hotline", new String[] {"1".repeat(31)});
        for (var c : cases.entrySet()) {
            for (String value : c.getValue()) {
                Map<String, String> body = profile();
                body.put(c.getKey(), value);
                putProfile(token, body).andExpect(status().isBadRequest());
            }
        }

        mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(r -> assertThat(r.getResponse().getContentAsString()).isEqualTo(before));
        assertThat(auditLogs.count()).isZero();
    }

    @Test
    void openingHoursMustBeARangeTheBookingRulesCanRead() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        for (String value :
                new String[] {
                    "mở cả ngày", "10h - 22h", "25:00 - 26:00", "10:00 - 22:75", "10:00"
                }) {
            Map<String, String> body = profile();
            body.put("openingHours", value);
            putProfile(token, body)
                    .andExpect(status().isBadRequest())
                    .andExpect(
                            jsonPath("$.detail")
                                    .value(org.hamcrest.Matchers.containsString("10:00 - 22:00")));
        }
        assertThat(settingsRepo.findBySingletonKey(1).orElseThrow().getOpeningHours())
                .isEqualTo(original.getOpeningHours());

        for (String value :
                new String[] {"10:00 - 22:00", "Thứ 2 - CN: 9h30 – 23h00", "18:00 - 02:00"}) {
            Map<String, String> body = profile();
            body.put("openingHours", value);
            putProfile(token, body).andExpect(status().isOk());
        }
    }

    @Test
    void weeklyHoursSaveEachDayAndWriteTheSummaryForTheGuestSite() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        Map<String, Object> body = new LinkedHashMap<>(profile());
        body.put("openingHours", "ignored when the 7 days are sent");
        body.put("weeklyHours", week("10:00", "22:00", "09:00", "23:00", false));
        putProfile(token, body)
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.openingHours")
                                .value("T2: nghỉ · T3 - T6: 10:00 - 22:00 · T7, CN: 09:00 - 23:00"))
                .andExpect(jsonPath("$.weeklyHours[0].open").value(false))
                .andExpect(jsonPath("$.weeklyHours[1].openTime").value("10:00"))
                .andExpect(jsonPath("$.weeklyHours[6].closeTime").value("23:00"));
        assertThat(settingsRepo.findBySingletonKey(1).orElseThrow().getWeeklyHours())
                .isEqualTo(
                        "off;10:00-22:00;10:00-22:00;10:00-22:00;10:00-22:00;09:00-23:00;09:00-23:00");

        // Overnight close and the same hours every day.
        body.put("weeklyHours", week("18:00", "02:00", "18:00", "02:00", true));
        putProfile(token, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openingHours").value("18:00 - 02:00 hằng ngày"));

        // An old client that only sends the text keeps the table while the text is unchanged.
        Map<String, String> old = profile();
        old.put("openingHours", "18:00 - 02:00 hằng ngày");
        putProfile(token, old).andExpect(jsonPath("$.weeklyHours[0].open").value(true));
        assertThat(settingsRepo.findBySingletonKey(1).orElseThrow().getWeeklyHours()).isNotNull();
        old.put("openingHours", "11:00 - 21:00");
        putProfile(token, old)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weeklyHours[3].openTime").value("11:00"));
        assertThat(settingsRepo.findBySingletonKey(1).orElseThrow().getWeeklyHours()).isNull();
    }

    @Test
    void weeklyHoursRejectBadDays() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        String before = settingsRepo.findBySingletonKey(1).orElseThrow().getWeeklyHours();
        Map<String, Object> body = new LinkedHashMap<>(profile());

        body.put("weeklyHours", week("10:00", "22:00", "10:00", "22:00", true).subList(0, 6));
        putProfile(token, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("7")));

        body.put("weeklyHours", week("10:00", "11:00", "10:00", "22:00", true));
        putProfile(token, body)
                .andExpect(status().isBadRequest())
                .andExpect(
                        jsonPath("$.detail")
                                .value(org.hamcrest.Matchers.containsString("ít nhất 2 giờ")));

        body.put("weeklyHours", week("10:75", "22:00", "10:00", "22:00", true));
        putProfile(token, body)
                .andExpect(status().isBadRequest())
                .andExpect(
                        jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("HH:mm")));

        var allClosed = new ArrayList<Map<String, Object>>();
        for (int d = 1; d <= 7; d++)
            allClosed.add(Map.of("dayOfWeek", d, "open", false, "openTime", "", "closeTime", ""));
        body.put("weeklyHours", allClosed);
        putProfile(token, body).andExpect(status().isBadRequest());

        assertThat(settingsRepo.findBySingletonKey(1).orElseThrow().getWeeklyHours())
                .isEqualTo(before);
    }

    /** Mon..Fri get the first range, Sat and Sun the second; Monday is off unless mondayOpen. */
    private static List<Map<String, Object>> week(
            String open,
            String close,
            String weekendOpen,
            String weekendClose,
            boolean mondayOpen) {
        var days = new ArrayList<Map<String, Object>>();
        for (int d = 1; d <= 7; d++) {
            boolean weekend = d >= 6;
            days.add(
                    Map.of(
                            "dayOfWeek",
                            d,
                            "open",
                            d != 1 || mondayOpen,
                            "openTime",
                            weekend ? weekendOpen : open,
                            "closeTime",
                            weekend ? weekendClose : close));
        }
        return days;
    }

    @Test
    void accessControl() throws Exception {
        saveUser("a3-manager@restosphere.test", Role.MANAGER);
        mockMvc.perform(
                        get(URL).header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer("a3-manager@restosphere.test")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());

        String adminToken = bearer(ADMIN_EMAIL);
        admin.setEnabled(false);
        users.save(admin);
        mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isForbidden());
        putProfile(adminToken, profile()).andExpect(status().isForbidden());
    }

    /** Body hop le voi 11 field, mac dinh rong tru name. */
    private Map<String, String> profile() {
        Map<String, String> body = new LinkedHashMap<>();
        for (String f :
                new String[] {
                    "description",
                    "address",
                    "hotline",
                    "email",
                    "openingHours",
                    "facebook",
                    "instagram",
                    "tiktok",
                    "logoUrl",
                    "coverUrl"
                }) {
            body.put(f, "");
        }
        body.put("name", "A3 Restaurant");
        return body;
    }

    private ResultActions putProfile(String token, Map<String, ?> body) throws Exception {
        return mockMvc.perform(
                put(URL).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(body)));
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
