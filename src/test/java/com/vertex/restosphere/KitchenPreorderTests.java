package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.service.ReservationWorkflow;
import com.vertex.restosphere.service.WorkspaceService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

/** T4: the kitchen sees and cooks preorders before the guest arrives, and is told when. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class KitchenPreorderTests {
    static final String API = "/api/v1/kitchen/preorders";

    @Autowired MockMvc mvc;
    @Autowired WorkspaceStore db;
    @Autowired WorkspaceService workspace;
    @Autowired ReservationWorkflow reservations;

    Employee reception;
    Employee kitchen;
    Area area;
    RestaurantTable table;
    MenuItem crab;
    MenuItem soup;
    int bookings;

    @BeforeEach
    void setUp() {
        reception = staff(Role.RECEPTIONIST);
        kitchen = staff(Role.KITCHEN);
        area = new Area();
        area.setName("Pre " + UUID.randomUUID());
        db.save(area);
        table = new RestaurantTable();
        table.setArea(area);
        table.setCode("P-" + UUID.randomUUID().toString().substring(0, 8));
        table.setCapacity(4);
        table.setStatus(TableStatus.AVAILABLE);
        db.save(table);
        var s = db.lock();
        s.setOpeningHours(null);
        s.setBookingWindowDays(365);
        s.setDepositRatePercent(100);
        s.setGroupGuestThreshold(200);
        s.setPreorderLeadMinutes(30);
        s.setHoldMinutes(15);
        s.setNoShowMinutes(30);
        crab = dish("Cua", "100000");
        soup = dish("Canh", "50000");
    }

    Employee staff(Role role) {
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

    MenuItem dish(String name, String price) {
        var category = new MenuCategory();
        category.setName("Cat " + UUID.randomUUID());
        db.save(category);
        var menu = new MenuItem();
        menu.setName(name);
        menu.setCategory(category);
        menu.setPrice(new BigDecimal(price));
        return db.save(menu);
    }

    Map<String, Object> line(MenuItem item, int quantity) {
        return map("menuItemId", id(item), "quantity", quantity);
    }

    Reservation booking(List<Map<String, Object>> preorder) {
        int n = ++bookings;
        var input =
                map(
                        "customer",
                        map("name", "Khach " + n, "phone", "09080001" + String.format("%02d", n)),
                        "startsAt",
                        Instant.now().plusSeconds((n + 2) * 86400L).toString(),
                        "guests",
                        2,
                        "areaId",
                        id(area),
                        "tableId",
                        id(table),
                        "preorder",
                        preorder);
        var created =
                workspace.command(id(reception), map("type", "create", "input", input))
                        .get("reservationId")
                        .toString();
        return db.get(Reservation.class, created);
    }

    /** A CONFIRMED booking whose time is moved to {@code minutes} from now. */
    Reservation confirmed(int minutes, List<Map<String, Object>> preorder) {
        var r = booking(preorder);
        if (r.getDepositAmount() != null) {
            var p = new Payment();
            p.setReservation(r);
            p.setAmount(r.getDepositAmount());
            p.setMethod(Payment.Method.PAYOS);
            p.setStatus(Payment.Status.COMPLETED);
            p.setPaidAt(Instant.now());
            db.save(p);
            r.getPayments().add(p);
        }
        workspace.command(id(reception), map("type", "confirm", "id", id(r)));
        assertThat(r.getStatus()).isEqualTo(Reservation.Status.CONFIRMED);
        r.setStartsAt(Instant.now().plusSeconds(minutes * 60L));
        return r;
    }

    ReservationItem item(Reservation r, MenuItem menu) {
        return db.query(ReservationItem.class, "from ReservationItem i where i.reservation=?1", r)
                .stream()
                .filter(i -> i.getMenuItem().getId().equals(menu.getId()))
                .findFirst()
                .orElseThrow();
    }

    String itemsJson(ReservationItem... items) {
        var sb = new StringBuilder("{\"items\":[");
        for (int i = 0; i < items.length; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"id\":\"")
                    .append(items[i].getId())
                    .append("\",\"version\":")
                    .append(items[i].getVersion())
                    .append('}');
        }
        return sb.append("]}").toString();
    }

    org.springframework.test.web.servlet.ResultActions send(
            Employee as, String path, String json) throws Exception {
        db.flush();
        return mvc.perform(
                post(API + path).with(as(as)).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    String list() throws Exception {
        db.flush();
        return mvc.perform(get(API).with(as(kitchen)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    List<Map<String, Object>> entry(String body, Reservation r) {
        return JsonPath.read(body, "$[?(@.id=='" + id(r) + "')]");
    }

    long notices(String kind, Role role, Reservation r) {
        return db.query(
                        Notification.class,
                        "from Notification n where n.kind=?1 and n.audienceRole=?2 and n.path=?3",
                        kind,
                        role,
                        id(r))
                .size();
    }

    @Test
    void listShowsOnlyConfirmedPreordersDueWithinThreeHoursWithTheirCookTime() throws Exception {
        var due = confirmed(60, List.of(line(crab, 2), line(soup, 1)));
        var far = confirmed(300, List.of(line(crab, 1)));
        var noDishes = confirmed(60, List.of());
        var pending = booking(List.of(line(crab, 1)));
        pending.setStartsAt(Instant.now().plusSeconds(3600));

        var body = list();

        var shown = entry(body, due);
        assertThat(shown).hasSize(1);
        var e = shown.getFirst();
        assertThat(e).containsEntry("code", due.getCode()).containsEntry("guests", 2);
        assertThat(e.get("tables")).isEqualTo(List.of(table.getCode()));
        var startsAt = Instant.parse((String) e.get("startsAt"));
        var cookFrom = Instant.parse((String) e.get("cookFrom"));
        assertThat(Duration.between(cookFrom, startsAt)).isEqualTo(Duration.ofMinutes(30));
        List<Map<String, Object>> items = JsonPath.read(body, "$[?(@.id=='" + id(due) + "')].items[*]");
        assertThat(items).hasSize(2);
        assertThat(items.getFirst()).containsEntry("status", "WAITING").containsKey("version");
        assertThat(entry(body, far)).isEmpty();
        assertThat(entry(body, noDishes)).isEmpty();
        assertThat(entry(body, pending)).isEmpty();
    }

    @Autowired com.vertex.restosphere.service.WorkspaceSnapshots snapshots;

    @Test
    @SuppressWarnings("unchecked")
    void receptionSeesTheKitchenStateOfEachPreorderDish() {
        var r = confirmed(60, List.of(line(crab, 1), line(soup, 1)));
        item(r, crab).setStatus(ReservationItem.Status.READY);
        var rejected = item(r, soup);
        rejected.setStatus(ReservationItem.Status.REJECTED);
        rejected.setRejectionReason("Hết nguyên liệu");
        db.flush();

        var reservations = (List<Map<String, Object>>) snapshots.snapshot("staff", reception).get("reservations");
        var mine =
                reservations.stream().filter(m -> id(r).equals(String.valueOf(m.get("id")))).findFirst().orElseThrow();
        var dishes = (List<Map<String, Object>>) mine.get("preorder");

        assertThat(dishes).hasSize(2);
        var byMenu = dishes.stream().collect(java.util.stream.Collectors.toMap(m -> String.valueOf(m.get("menuItemId")), m -> m));
        assertThat(byMenu.get(id(crab))).containsEntry("status", ReservationItem.Status.READY);
        assertThat(byMenu.get(id(soup)))
                .containsEntry("status", ReservationItem.Status.REJECTED)
                .containsEntry("rejectionReason", "Hết nguyên liệu");
    }

    @Test
    void onlyKitchenMayUseTheApi() throws Exception {
        mvc.perform(get(API)).andExpect(status().isUnauthorized());
        mvc.perform(get(API).with(as(staff(Role.WAITER)))).andExpect(status().isForbidden());
        mvc.perform(get(API).with(as(reception))).andExpect(status().isForbidden());
    }

    @Test
    void startThenCompleteMovesTheItemAndTellsReception() throws Exception {
        var r = confirmed(60, List.of(line(crab, 1), line(soup, 1)));
        var crabItem = item(r, crab);

        send(kitchen, "/items/start", itemsJson(crabItem)).andExpect(status().isOk());
        assertThat(crabItem.getStatus()).isEqualTo(ReservationItem.Status.PREPARING);
        assertThat(crabItem.getChef().getId()).isEqualTo(kitchen.getId());
        assertThat(crabItem.getStartedAt()).isNotNull();
        assertThat(item(r, soup).getStatus()).isEqualTo(ReservationItem.Status.WAITING);
        assertThat(notices("PREORDER_READY", Role.RECEPTIONIST, r)).isZero();

        send(kitchen, "/items/complete", itemsJson(crabItem)).andExpect(status().isOk());
        assertThat(crabItem.getStatus()).isEqualTo(ReservationItem.Status.READY);
        assertThat(crabItem.getReadyAt()).isNotNull();
        assertThat(notices("PREORDER_READY", Role.RECEPTIONIST, r)).isEqualTo(1);
    }

    @Test
    void transitionsAreGuardedByStatusVersionAndBookingState() throws Exception {
        var r = confirmed(60, List.of(line(crab, 1)));
        var crabItem = item(r, crab);

        send(kitchen, "/items/complete", itemsJson(crabItem)).andExpect(status().isConflict());

        send(kitchen, "/items/start", "{\"items\":[{\"id\":\"" + crabItem.getId() + "\",\"version\":99}]}")
                .andExpect(status().isConflict());
        assertThat(crabItem.getStatus()).isEqualTo(ReservationItem.Status.WAITING);

        send(kitchen, "/items/start", itemsJson(crabItem)).andExpect(status().isOk());
        send(kitchen, "/items/start", itemsJson(crabItem)).andExpect(status().isConflict());

        var pending = booking(List.of(line(soup, 1)));
        send(kitchen, "/items/start", itemsJson(item(pending, soup))).andExpect(status().isConflict());
        assertThat(item(pending, soup).getStatus()).isEqualTo(ReservationItem.Status.WAITING);

        send(staff(Role.WAITER), "/items/start", itemsJson(crabItem)).andExpect(status().isForbidden());
    }

    @Test
    void rejectNeedsAReasonAndTellsReceptionAndManager() throws Exception {
        var r = confirmed(60, List.of(line(crab, 1), line(soup, 1)));
        var crabItem = item(r, crab);
        var url = "/items/" + crabItem.getId() + "/reject";

        send(kitchen, url, "{\"version\":" + crabItem.getVersion() + ",\"reason\":\"het\"}")
                .andExpect(status().isBadRequest());
        send(kitchen, url, "{\"version\":" + crabItem.getVersion() + ",\"reason\":\"" + "x".repeat(201) + "\"}")
                .andExpect(status().isBadRequest());
        assertThat(crabItem.getStatus()).isEqualTo(ReservationItem.Status.WAITING);

        send(kitchen, url, "{\"version\":" + crabItem.getVersion() + ",\"reason\":\"Hết cua tươi\"}")
                .andExpect(status().isOk());

        assertThat(crabItem.getStatus()).isEqualTo(ReservationItem.Status.REJECTED);
        assertThat(crabItem.getRejectionReason()).isEqualTo("Hết cua tươi");
        assertThat(notices("PREORDER_REJECTED", Role.RECEPTIONIST, r)).isEqualTo(1);
        assertThat(notices("PREORDER_REJECTED", Role.MANAGER, r)).isEqualTo(1);

        var ready = item(r, soup);
        ready.setStatus(ReservationItem.Status.READY);
        db.flush();
        send(kitchen, "/items/" + ready.getId() + "/reject", "{\"version\":" + ready.getVersion() + ",\"reason\":\"Không làm được\"}")
                .andExpect(status().isConflict());
    }

    @Test
    void fireIsSentOnceWhenCookingTimeArrives() {
        var due = confirmed(20, List.of(line(crab, 1)));
        var later = confirmed(120, List.of(line(crab, 1)));

        reservations.expireNoShows();
        assertThat(notices("PREORDER_FIRE", Role.KITCHEN, due)).isEqualTo(1);
        assertThat(notices("PREORDER_FIRE", Role.KITCHEN, later)).isZero();

        reservations.expireNoShows();
        assertThat(notices("PREORDER_FIRE", Role.KITCHEN, due)).isEqualTo(1);
    }

    @Test
    void fireIsSkippedWhenNothingIsWaitingAnymore() {
        var r = confirmed(20, List.of(line(crab, 1)));
        item(r, crab).setStatus(ReservationItem.Status.PREPARING);

        reservations.expireNoShows();

        assertThat(notices("PREORDER_FIRE", Role.KITCHEN, r)).isZero();
    }

    @Test
    void waitingIsSentOnceWhenAReadyDishOutlivesTheHoldTime() {
        var late = confirmed(-16, List.of(line(crab, 1)));
        item(late, crab).setStatus(ReservationItem.Status.READY);
        var onTime = confirmed(-10, List.of(line(crab, 1)));
        item(onTime, crab).setStatus(ReservationItem.Status.READY);
        var notCooked = confirmed(-16, List.of(line(crab, 1)));

        reservations.expireNoShows();
        reservations.expireNoShows();

        assertThat(notices("PREORDER_WAITING", Role.KITCHEN, late)).isEqualTo(1);
        assertThat(notices("PREORDER_WAITING", Role.RECEPTIONIST, late)).isEqualTo(1);
        assertThat(notices("PREORDER_WAITING", Role.KITCHEN, onTime)).isZero();
        assertThat(notices("PREORDER_WAITING", Role.KITCHEN, notCooked)).isZero();
    }
}
