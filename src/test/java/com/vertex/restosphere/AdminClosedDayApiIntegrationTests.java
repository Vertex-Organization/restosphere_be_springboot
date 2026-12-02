package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.RestaurantSettings;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.ClosedDayRepository;
import com.vertex.restosphere.repository.EmployeeRepository;
import com.vertex.restosphere.repository.RefreshTokenRepository;
import com.vertex.restosphere.repository.ReservationRepository;
import com.vertex.restosphere.repository.RestaurantSettingsRepository;
import com.vertex.restosphere.service.impl.ReservationWorkflowImpl;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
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

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class AdminClosedDayApiIntegrationTests {

    private static final String ADMIN_EMAIL = "cd-admin@restosphere.test";
    private static final String PASSWORD = "correct-horse-battery";
    private static final String URL = "/api/v1/admin/settings/closed-days";

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository users;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired AuditLogRepository auditLogs;
    @Autowired ClosedDayRepository closedDays;
    @Autowired ReservationRepository reservations;
    @Autowired RestaurantSettingsRepository settingsRepo;
    @Autowired PasswordEncoder passwordEncoder;

    final List<Reservation> created = new ArrayList<>();
    LocalDate today;
    LocalDate firstClosable;

    @BeforeEach
    void setUp() {
        cleanUsers();
        closedDays.deleteAll();
        saveUser(ADMIN_EMAIL, Role.ADMIN);
        today = LocalDate.now(zone());
        firstClosable =
                ReservationWorkflowImpl.lastBookableDate(settings(), Instant.now()).plusDays(1);
    }

    RestaurantSettings settings() {
        return settingsRepo
                .findBySingletonKey(1)
                .orElseGet(
                        () -> {
                            var fresh = new RestaurantSettings();
                            fresh.setName("RestoSphere");
                            return settingsRepo.save(fresh);
                        });
    }

    ZoneId zone() {
        return ZoneId.of(settings().getTimezone());
    }

    @AfterEach
    void tearDown() {
        reservations.deleteAll(created);
        closedDays.deleteAll();
        cleanUsers();
    }

    void cleanUsers() {
        auditLogs.deleteAll();
        refreshTokens.deleteAll();
        users.deleteAll();
    }

    @Test
    void adminAddsListsAndRemovesClosedDaysWithAudit() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        var start = firstClosable.plusDays(13);
        String id =
                JsonPath.read(
                        create(token, start, start.plusDays(2), "  Nghỉ Tết  ")
                                .andExpect(status().isCreated())
                                .andExpect(jsonPath("$.reason").value("Nghỉ Tết"))
                                .andReturn()
                                .getResponse()
                                .getContentAsString(),
                        "$.id");
        create(token, start.plusDays(10), null, "")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.endDate").value(start.plusDays(10).toString()))
                .andExpect(jsonPath("$.reason").value(""));

        mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].startDate").value(start.toString()));
        mockMvc.perform(get("/api/v1/reservations/settings"))
                .andExpect(jsonPath("$.closedDays.length()").value(2))
                .andExpect(jsonPath("$.closedDays[0].reason").value("Nghỉ Tết"));

        mockMvc.perform(delete(URL + "/" + id).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete(URL + "/" + id).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNotFound());
        assertThat(closedDays.count()).isEqualTo(1);
        assertThat(auditLogs.findAll())
                .filteredOn(a -> "CLOSED_DAY".equals(a.getTargetType()))
                .hasSize(3);
    }

    @Test
    void invalidRangesAndOverlapsAreRejected() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        var start = firstClosable;
        create(token, today.minusDays(1), null, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("startDate"));
        create(token, start, start.minusDays(1), null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("endDate"));
        create(token, start, null, "x".repeat(151)).andExpect(status().isBadRequest());
        create(token, start, start.plusDays(90), null).andExpect(status().isCreated());
        create(token, start.plusDays(59), start.plusDays(61), null)
                .andExpect(status().isConflict());
        assertThat(closedDays.count()).isEqualTo(1);
    }

    @Test
    void closedDaysMustStartAfterTheLastBookableDayAndFollowTheWindow() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        var s = settings();
        int window = s.getBookingWindowDays();
        try {
            s.setBookingWindowDays(7);
            settingsRepo.save(s);
            var last = today.plusDays(7);
            var expected =
                    "Chỉ khai ngày nghỉ từ ngày "
                            + last.plusDays(1)
                                    .format(
                                            java.time.format.DateTimeFormatter.ofPattern(
                                                    "dd/MM/yyyy"))
                            + " trở đi (ngoài khoảng khách đang đặt được).";
            for (var inside : List.of(today, today.plusDays(1), last))
                create(token, inside, null, null)
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.field").value("startDate"))
                        .andExpect(jsonPath("$.detail").value(expected));
            create(token, last.plusDays(1), null, null).andExpect(status().isCreated());

            s.setBookingWindowDays(30);
            settingsRepo.save(s);
            create(token, last.plusDays(5), null, null)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.field").value("startDate"));
            create(token, today.plusDays(31), null, null).andExpect(status().isCreated());
            assertThat(closedDays.count()).isEqualTo(2);
        } finally {
            s.setBookingWindowDays(window);
            settingsRepo.save(s);
        }
    }

    @Test
    void dayWithActiveBookingsCannotBeClosedButCancelledOnesDoNotCount() throws Exception {
        String token = bearer(ADMIN_EMAIL);
        var day = firstClosable.plusDays(2);
        var active = booking(day, Reservation.Status.CONFIRMED);
        booking(day, Reservation.Status.CANCELLED);
        create(token, day, null, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("Còn 1")));
        active.setStatus(Reservation.Status.CANCELLED);
        reservations.save(active);
        create(token, day, null, null).andExpect(status().isCreated());
    }

    @Test
    void onlyAdminsManageClosedDays() throws Exception {
        saveUser("cd-manager@restosphere.test", Role.MANAGER);
        String manager = bearer("cd-manager@restosphere.test");
        mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, manager))
                .andExpect(status().isForbidden());
        create(manager, firstClosable, null, null).andExpect(status().isForbidden());
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }

    private Reservation booking(LocalDate day, Reservation.Status status) {
        var zone = zone();
        var r = new Reservation();
        r.setCode("CD-" + created.size() + "-" + System.nanoTime() % 100000);
        r.setCustomerName("Closed day guest");
        r.setPhone("0909000" + (100 + created.size()));
        r.setGuestCount(2);
        r.setSource(Reservation.Source.PHONE);
        r.setStatus(status);
        r.setStartsAt(day.atTime(19, 0).atZone(zone).toInstant());
        r.setEndsAt(day.atTime(21, 0).atZone(zone).toInstant());
        created.add(reservations.save(r));
        return r;
    }

    private ResultActions create(String token, LocalDate start, LocalDate end, String reason)
            throws Exception {
        var body = new StringBuilder("{\"startDate\":\"" + start + "\"");
        if (end != null) body.append(",\"endDate\":\"").append(end).append("\"");
        if (reason != null) body.append(",\"reason\":\"").append(reason).append("\"");
        return mockMvc.perform(
                post(URL)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.append("}").toString()));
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
