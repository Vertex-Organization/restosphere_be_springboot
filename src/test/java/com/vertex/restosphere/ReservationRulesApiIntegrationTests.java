package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.entity.AuditLog;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.MenuCategory;
import com.vertex.restosphere.entity.MenuItem;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.ReservationWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import com.vertex.restosphere.service.impl.ReservationMailer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ReservationRulesApiIntegrationTests {
    static final String RULES = "/api/v1/admin/settings/reservation-rules";
    static final String CLOSED = "/api/v1/admin/settings/closed-days";

    @Autowired MockMvc mvc;
    @Autowired WorkspaceStore db;
    @Autowired ReservationWorkflow reservations;
    @MockitoSpyBean ReservationMailer mailer;

    Employee admin;
    Area area;

    @BeforeEach
    void setUp() {
        admin = user(Role.ADMIN);
        area = new Area();
        area.setName("Rules " + UUID.randomUUID());
        db.save(area);
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("RR-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(100);
        t.setStatus(TableStatus.AVAILABLE);
        db.save(t);
        var s = db.lock();
        s.setOpeningHours(null);
        s.setBookingWindowDays(365);
        s.setDepositRatePercent(50);
        s.setGroupGuestThreshold(20);
        s.setGroupDepositAmount(2_000_000);
    }

    Employee user(Role role) {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName(role.name());
        u.setPasswordHash("unused");
        u.setRole(role);
        return db.save(u);
    }

    RequestPostProcessor as(Employee u) {
        return jwt().jwt(j -> j.subject(u.getId().toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_" + u.getRole()));
    }

    MenuItem dish(String price) {
        var category = new MenuCategory();
        category.setName("Rules " + UUID.randomUUID());
        db.save(category);
        var item = new MenuItem();
        item.setName("Lẩu");
        item.setCategory(category);
        item.setPrice(new BigDecimal(price));
        return db.save(item);
    }

    LocalDate today() {
        return LocalDate.now(zone());
    }

    ZoneId zone() {
        return ZoneId.of(db.lock().getTimezone());
    }

    Map<String, Object> phoneBooking(int guests, String price, LocalDate day) {
        List<Map<String, Object>> preorder =
                price == null
                        ? List.of()
                        : List.of(map("menuItemId", id(dish(price)), "quantity", 1));
        return map(
                "customer",
                map("name", "Đoàn", "phone", "0906" + (100000 + (int) (Math.random() * 899999))),
                "startsAt",
                day.atTime(12, 0).atZone(zone()).toInstant().toString(),
                "guests",
                guests,
                "areaId",
                id(area),
                "counter",
                true,
                "preorder",
                preorder);
    }

    Reservation book(int guests, String price, LocalDate day) {
        return reservations.create(phoneBooking(guests, price, day), admin, false, false);
    }

    String rules(int window, int rate, int threshold, long amount) {
        return """
                {"bookingWindowDays":%d,"depositRatePercent":%d,
                 "groupGuestThreshold":%d,"groupDepositAmount":%d}
                """
                .formatted(window, rate, threshold, amount);
    }

    @Test
    void depositUsesRateAndGroupMinimum() {
        var day = today().plusDays(3);
        assertEquals(new BigDecimal("3000000"), book(25, "6000000", day).getDepositAmount());
        assertEquals(new BigDecimal("2000000"), book(25, null, day).getDepositAmount());
        assertEquals(new BigDecimal("500000"), book(8, "1000000", day).getDepositAmount());
        assertNull(book(8, null, day).getDepositAmount());
    }

    @Test
    void adminReadsAndUpdatesRulesAtTheBoundaries() throws Exception {
        mvc.perform(get(RULES).with(as(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingWindowDays").value(365))
                .andExpect(jsonPath("$.depositRatePercent").value(50));
        long revision = db.lock().getRevision();
        for (String body : List.of(rules(1, 0, 2, 0), rules(365, 100, 200, 50_000_000))) {
            mvc.perform(
                            put(RULES)
                                    .with(as(admin))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                    .andExpect(status().isOk());
        }
        var s = db.lock();
        assertEquals(100, s.getDepositRatePercent());
        assertEquals(200, s.getGroupGuestThreshold());
        assertEquals(50_000_000, s.getGroupDepositAmount());
        assertEquals(revision + 2, s.getRevision());
        assertEquals(
                2,
                db.query(
                                AuditLog.class,
                                "from AuditLog a where a.actor=?1 and a.action=?2",
                                admin,
                                "RESERVATION_RULES_UPDATED")
                        .size());
        assertEquals(
                new BigDecimal("1000000"),
                book(2, "1000000", today().plusDays(1)).getDepositAmount());
    }

    @Test
    void invalidRulesAreRejectedPerField() throws Exception {
        Map<String, String[]> cases =
                Map.of(
                        rules(0, 50, 20, 0),
                        new String[] {
                            "bookingWindowDays", "Số ngày cho phép đặt trước phải từ 1 đến 365."
                        },
                        rules(365, 101, 20, 0),
                        new String[] {"depositRatePercent", "Tỷ lệ cọc phải từ 0 đến 100%."},
                        rules(365, 50, 201, 0),
                        new String[] {
                            "groupGuestThreshold", "Ngưỡng khách đoàn phải từ 2 đến 200."
                        },
                        rules(365, 50, 20, 50_000_001),
                        new String[] {
                            "groupDepositAmount", "Tiền cọc khách đoàn phải từ 0 đến 50.000.000đ."
                        });
        for (var c : cases.entrySet()) {
            mvc.perform(
                            put(RULES)
                                    .with(as(admin))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(c.getKey()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors." + c.getValue()[0]).value(c.getValue()[1]));
        }
        mvc.perform(get(RULES).with(as(user(Role.MANAGER)))).andExpect(status().isForbidden());
    }

    @Test
    void bookingBeyondTheWindowIsRejected() {
        db.lock().setBookingWindowDays(10);
        var error = assertThrows(ApiException.class, () -> book(2, null, today().plusDays(12)));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertEquals(
                "Không đặt bàn vào thời điểm đã qua hoặc quá 10 ngày tới.", error.getMessage());
        book(2, null, today().plusDays(9));
        var settings = reservations.settings();
        assertEquals(10, settings.get("bookingWindowDays"));
        assertEquals(20, settings.get("groupGuestThreshold"));
    }

    @Test
    void closedDayBlocksBookingsUntilDeleted() throws Exception {
        var day = today().plusDays(20);
        var body = "{\"day\":\"" + day + "\",\"reason\":\"Bảo trì\"}";
        String created =
                mvc.perform(
                                post(CLOSED)
                                        .with(as(admin))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.day").value(day.toString()))
                        .andExpect(jsonPath("$.reason").value("Bảo trì"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String closedId = JsonPath.read(created, "$.id");
        mvc.perform(get(CLOSED).with(as(admin)))
                .andExpect(jsonPath("$[?(@.id == '%s')].day".formatted(closedId)).exists());
        mvc.perform(
                        post(CLOSED)
                                .with(as(admin))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Ngày này đã là ngày nghỉ."));
        @SuppressWarnings("unchecked")
        var listed = (List<String>) reservations.settings().get("closedDays");
        assertTrue(listed.contains(day.toString()));

        var error = assertThrows(ApiException.class, () -> book(2, null, day));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertEquals("startsAt", error.getField());
        assertEquals(
                "Nhà hàng nghỉ ngày "
                        + day.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                        + ", vui lòng chọn ngày khác.",
                error.getMessage());

        mvc.perform(delete(CLOSED + "/" + closedId).with(as(admin)))
                .andExpect(status().isNoContent());
        assertEquals(Reservation.Status.PENDING, book(2, null, day).getStatus());
        assertEquals(
                2,
                db.query(
                                AuditLog.class,
                                "from AuditLog a where a.actor=?1 and a.action like 'CLOSED_DAY_%'",
                                admin)
                        .size());
    }

    @Test
    void closedDayIsRejectedInThePastOrWithActiveBookings() throws Exception {
        mvc.perform(
                        post(CLOSED)
                                .with(as(admin))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"day\":\"" + today().minusDays(1) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(
                        jsonPath("$.detail").value("Không thể khai báo ngày nghỉ trong quá khứ."));
        var day = today().plusDays(25);
        for (int i = 0; i < 3; i++) {
            book(2, null, day);
        }
        mvc.perform(
                        post(CLOSED)
                                .with(as(admin))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"day\":\"" + day + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(
                        jsonPath("$.detail")
                                .value(
                                        "Ngày "
                                                + day.format(
                                                        java.time.format.DateTimeFormatter
                                                                .ofPattern("dd/MM/yyyy"))
                                                + " còn 3 lịch đặt chưa xử lý, hãy dời hoặc"
                                                + " hủy trước khi khai báo ngày nghỉ."));
        mvc.perform(get(CLOSED).with(as(user(Role.MANAGER)))).andExpect(status().isForbidden());
    }
}
