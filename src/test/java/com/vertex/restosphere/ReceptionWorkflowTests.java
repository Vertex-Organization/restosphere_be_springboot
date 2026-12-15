package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.*;
import static org.junit.jupiter.api.Assertions.*;

import com.vertex.restosphere.common.enums.*;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.*;
import com.vertex.restosphere.service.impl.ReservationMailer;
import com.vertex.restosphere.service.impl.ReservationWorkflowImpl;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

/** Reception (mobile staff workspace) and public customer reservation workflows. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class ReceptionWorkflowTests {
    @Autowired WorkspaceStore db;
    @Autowired WorkspaceService workspace;
    @Autowired ReservationWorkflow reservations;
    @Autowired BillingWorkflow billing;
    @Autowired MockMvc mvc;
    @MockitoSpyBean ReservationMailer mailer;

    Employee user(Role role) {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName(role.name());
        u.setPasswordHash("unused");
        u.setRole(role);
        return db.save(u);
    }

    Area area(String name) {
        var a = new Area();
        a.setName(name + " " + UUID.randomUUID());
        return db.save(a);
    }

    RestaurantTable table(Area area, int capacity) {
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("R-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(capacity);
        t.setStatus(TableStatus.AVAILABLE);
        return db.save(t);
    }

    void payDeposit(Reservation r) {
        var p = new Payment();
        p.setReservation(r);
        p.setAmount(r.getDepositAmount());
        p.setMethod(Payment.Method.PAYOS);
        p.setStatus(Payment.Status.COMPLETED);
        p.setPaidAt(Instant.now());
        db.save(p);
        r.getPayments().add(p);
    }

    Reservation byCode(String code) {
        return db.query(Reservation.class, "from Reservation r where r.code = ?1", code).getFirst();
    }

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> list(Map<String, Object> state, String key) {
        return (List<Map<String, Object>>) state.get(key);
    }

    Map<String, Object> run(Employee user, Object... args) {
        return workspace.command(id(user), map(args));
    }

    boolean hasKind(Employee user, String workspaceName, String key, String kind) {
        return list(workspace.load(workspaceName, id(user)), key).stream()
                .anyMatch(n -> kind.equals(n.get("kind")));
    }

    @Test
    void reservationPhoneNormalizesOnCreationAndEdit() {
        var area = area("Phone normalization");
        table(area, 4);
        var input =
                map(
                        "name",
                        "Guest",
                        "phone",
                        "+84706710269",
                        "startsAt",
                        Instant.now().plusSeconds(7200).toString(),
                        "guests",
                        2,
                        "areaId",
                        id(area));
        var booking = reservations.createPublic(input);
        String code = booking.get("code").toString();
        var r = byCode(code);
        assertEquals("0706710269", r.getPhone());
        for (String phone : List.of("0706710269", "+84706710269")) {
            assertEquals(code, reservations.lookup(map("code", code, "phone", phone)).get("code"));
        }
        input.put("customer", map("name", "Guest", "phone", "+84901234567"));
        run(user(Role.RECEPTIONIST), "type", "edit", "id", id(r), "input", input);
        assertEquals("0901234567", r.getPhone());
        assertEquals(
                code, reservations.lookup(map("code", code, "phone", "+84901234567")).get("code"));
    }

    @Test
    void reservationWithoutAreaIsAutoAssignedAndInactiveAreasAreRejected() {
        var open = area("Open area");
        var closed = area("Closed area");
        closed.setActive(false);
        table(open, 4);
        table(closed, 4);
        var input =
                map(
                        "name",
                        "Guest",
                        "phone",
                        "0706710269",
                        "startsAt",
                        Instant.now().plusSeconds(7200).toString(),
                        "guests",
                        2);
        var booking = reservations.createPublic(input);
        var r = byCode(booking.get("code").toString());
        assertNull(r.getArea());
        run(user(Role.RECEPTIONIST), "type", "confirm", "id", id(r));
        assertEquals(Reservation.Status.CONFIRMED, r.getStatus());
        assertEquals(id(open), id(reservations.assignment(r).getTable().getArea()));

        input.put("areaId", id(closed));
        assertThrows(ApiException.class, () -> reservations.createPublic(input));
        var areas = (List<?>) reservations.settings().get("areas");
        assertTrue(areas.stream().noneMatch(a -> id(closed).equals(((Map<?, ?>) a).get("id"))));
    }

    @Test
    void legacyVietnamesePhoneLookupAndCancelAcceptBothFormsOnly() {
        var area = area("Legacy phone");
        table(area, 4);
        for (String cancelPhone : List.of("0706710269", "+84706710269")) {
            var booking =
                    reservations.createPublic(
                            map(
                                    "name",
                                    "Guest",
                                    "phone",
                                    "0706710269",
                                    "startsAt",
                                    Instant.now().plusSeconds(7200).toString(),
                                    "guests",
                                    2,
                                    "areaId",
                                    id(area)));
            String code = booking.get("code").toString();
            var r = byCode(code);
            r.setPhone("+84706710269");
            db.flush();
            for (String phone : List.of("0706710269", "+84706710269")) {
                assertEquals(
                        code, reservations.lookup(map("code", code, "phone", phone)).get("code"));
                assertEquals("+84706710269", r.getPhone());
            }
            for (String phone : List.of("0706710268", "+84706710268", "+1706710269")) {
                assertEquals(
                        org.springframework.http.HttpStatus.NOT_FOUND,
                        assertThrows(
                                        ApiException.class,
                                        () ->
                                                reservations.lookup(
                                                        map("code", code, "phone", phone)))
                                .getStatus());
                assertEquals(
                        org.springframework.http.HttpStatus.NOT_FOUND,
                        assertThrows(
                                        ApiException.class,
                                        () ->
                                                reservations.cancelPublic(
                                                        map(
                                                                "code", code, "phone", phone,
                                                                "reason", "Busy")))
                                .getStatus());
            }
            assertEquals(Reservation.Status.PENDING, r.getStatus());
            assertEquals(
                    Reservation.Status.CANCELLED,
                    reservations
                            .cancelPublic(map("code", code, "phone", cancelPhone, "reason", "Busy"))
                            .get("status"));
            assertEquals("+84706710269", r.getPhone());
        }
    }

    @Test
    void internationalReservationPhoneRemainsSupported() {
        var area = area("International phone");
        table(area, 4);
        var booking =
                reservations.createPublic(
                        map(
                                "name",
                                "Guest",
                                "phone",
                                "+14155552671",
                                "startsAt",
                                Instant.now().plusSeconds(7200).toString(),
                                "guests",
                                2,
                                "areaId",
                                id(area)));
        String code = booking.get("code").toString();
        assertEquals("+14155552671", byCode(code).getPhone());
        assertEquals(
                code,
                reservations.lookup(map("code", code, "phone", "+1 (415) 555-2671")).get("code"));
        assertThrows(
                ApiException.class,
                () -> reservations.lookup(map("code", code, "phone", "04155552671")));
    }

    @Test
    void codeLookupCancelAndConfirmAutoAssign() {
        var staff = user(Role.RECEPTIONIST);
        var area = area("Bookings");
        var table = table(area, 4);
        var input =
                map(
                        "name",
                        "Guest",
                        "phone",
                        "0901234567",
                        "startsAt",
                        Instant.now().plusSeconds(7200).toString(),
                        "guests",
                        2,
                        "areaId",
                        id(area),
                        "occasion",
                        "none",
                        "items",
                        List.of());
        var booking = reservations.createPublic(input);
        String code = booking.get("code").toString();
        String day =
                Instant.now()
                        .atZone(ZoneId.of(db.lock().getTimezone()))
                        .format(DateTimeFormatter.ofPattern("ddMMyy"));
        assertTrue(code.matches("RS-" + day + "-\\d{3}"), code);
        int seq = Integer.parseInt(code.substring(10));
        assertEquals(area.getName(), booking.get("areaName"));
        var r = byCode(code);
        reservations.assign(r, id(table));
        var second =
                reservations.create(
                        map(
                                "customer",
                                map("name", "Second", "phone", "0907654321"),
                                "startsAt",
                                r.getStartsAt().toString(),
                                "guests",
                                2,
                                "duration",
                                120,
                                "areaId",
                                id(area)),
                        staff,
                        false);
        assertEquals(String.format("RS-%s-%03d", day, seq + 1), second.getCode());
        var later =
                reservations.create(
                        map(
                                "customer",
                                map("name", "Later", "phone", "0907654322"),
                                "startsAt",
                                Instant.now().plusSeconds(5 * 86400).toString(),
                                "guests",
                                2,
                                "areaId",
                                id(area)),
                        staff,
                        false);
        assertEquals(
                String.format("RS-%s-%03d", day, seq + 2),
                later.getCode(),
                "code uses creation date, not arrival date");
        assertThrows(ApiException.class, () -> reservations.createPublic(input));
        assertThrows(
                ApiException.class,
                () ->
                        reservations.cancelPublic(
                                map("code", code, "phone", "0907654321", "reason", "x")));
        assertEquals(
                Reservation.Status.CANCELLED,
                reservations
                        .cancelPublic(map("code", code, "phone", "0901234567", "reason", "Busy"))
                        .get("status"));
        assertThrows(
                ApiException.class,
                () ->
                        reservations.cancelPublic(
                                map("code", code, "phone", "0901234567", "reason", "Again")));
        var web = byCode(reservations.createPublic(input).get("code").toString());
        run(staff, "type", "confirm", "id", id(web));
        assertEquals(
                id(table),
                id(reservations.assignment(web).getTable()),
                "confirm auto-assigns a free fitting table");
        assertThrows(ApiException.class, () -> run(staff, "type", "confirm", "id", id(second)));
    }

    @Test
    void receptionEditAssignCheckInAndNotifications() {
        var reception = user(Role.RECEPTIONIST);
        var waiter = user(Role.WAITER);
        var area = area("Reception");
        var other = area("Other");
        var small = table(area, 2);
        var big = table(area, 6);
        var otherTable = table(other, 4);
        var publicInput =
                map(
                        "name",
                        "Web",
                        "phone",
                        "0901111222",
                        "startsAt",
                        Instant.now().plusSeconds(1800).toString(),
                        "guests",
                        2,
                        "areaId",
                        id(area),
                        "tableId",
                        id(small));
        var web = byCode(reservations.createPublic(publicInput).get("code").toString());
        assertNull(reservations.assignment(web), "public callers must not pick a table");
        assertTrue(hasKind(reception, "staff", "notifications", "NEW_WEB_RESERVATION"));
        run(reception, "type", "assign", "id", id(web), "tableId", id(small));
        var customer = map("name", "Web", "phone", "0901111222");
        run(
                reception,
                "type",
                "edit",
                "id",
                id(web),
                "input",
                map(
                        "customer",
                        customer,
                        "startsAt",
                        web.getStartsAt().toString(),
                        "guests",
                        3,
                        "duration",
                        120,
                        "areaId",
                        id(other),
                        "tableId",
                        id(otherTable)));
        assertEquals(id(otherTable), id(reservations.assignment(web).getTable()));
        run(reception, "type", "confirm", "id", id(web));
        assertThrows(
                ApiException.class,
                () ->
                        run(
                                reception,
                                "type",
                                "edit",
                                "id",
                                id(web),
                                "input",
                                map(
                                        "customer",
                                        customer,
                                        "startsAt",
                                        web.getStartsAt().toString(),
                                        "guests",
                                        3,
                                        "areaId",
                                        id(other))));
        assertThrows(
                ApiException.class,
                () ->
                        run(
                                reception,
                                "type",
                                "request-exception",
                                "id",
                                id(web),
                                "reason",
                                "VIP window seat"));
        assertTrue(
                db.query(
                                ApprovalRequest.class,
                                "from ApprovalRequest r where r.targetId = ?1",
                                web.getId())
                        .isEmpty());
        var walkIn =
                map(
                        "customer",
                        map("name", "", "phone", "0903333444"),
                        "startsAt",
                        Instant.now().toString(),
                        "guests",
                        2,
                        "areaId",
                        id(area),
                        "tableId",
                        id(small));
        var denied =
                assertThrows(
                        ApiException.class,
                        () -> run(reception, "type", "create", "walkIn", true, "input", walkIn));
        assertEquals(403, denied.getStatus().value());
        assertTrue(denied.getMessage().contains("Phục vụ"));
        var gone =
                assertThrows(
                        ApiException.class,
                        () -> run(reception, "type", "handover", "id", id(web)),
                        "handover no longer exists");
        assertEquals(403, gone.getStatus().value());
        var waiterGone =
                assertThrows(
                        ApiException.class,
                        () ->
                                run(
                                        waiter,
                                        "type",
                                        "handover",
                                        "sessionId",
                                        UUID.randomUUID().toString()));
        assertEquals(400, waiterGone.getStatus().value());
        assertThrows(
                ApiException.class,
                () -> run(reception, "type", "check-in", "id", id(web), "actualGuests", 5),
                "five guests do not fit the assigned table");
        run(reception, "type", "assign", "id", id(web), "tableId", id(table(other, 6)));
        run(reception, "type", "check-in", "id", id(web), "actualGuests", 5);
        assertEquals(Reservation.Status.SEATED, web.getStatus());
        assertTrue(hasKind(waiter, "staff", "waiterNotifications", "RESERVATION_ARRIVED"));
        assertFalse(hasKind(waiter, "staff", "waiterNotifications", "HANDOVER"));
        publicInput.put("startsAt", Instant.now().plusSeconds(86400).toString());
        String second = reservations.createPublic(publicInput).get("code").toString();
        reservations.cancelPublic(
                map("code", second, "phone", "0901111222", "reason", "Change of plans"));
        assertTrue(hasKind(reception, "staff", "notifications", "RESERVATION_CANCELLED"));
    }

    @Test
    void bufferNoShowHoldAndReceptionRequests() {
        var reception = user(Role.RECEPTIONIST);
        var area = area("Buffer");
        table(area, 4);
        db.lock().setBufferMinutes(30);
        var start = Instant.now().plusSeconds(86400);
        reservations.createPublic(
                map(
                        "name",
                        "A",
                        "phone",
                        "0901000001",
                        "startsAt",
                        start.toString(),
                        "guests",
                        4,
                        "durationMinutes",
                        60,
                        "areaId",
                        id(area)));
        assertThrows(
                ApiException.class,
                () ->
                        reservations.createPublic(
                                map(
                                        "name",
                                        "B",
                                        "phone",
                                        "0901000002",
                                        "startsAt",
                                        start.plusSeconds(4200).toString(),
                                        "guests",
                                        4,
                                        "durationMinutes",
                                        60,
                                        "areaId",
                                        id(area))),
                "inside buffer");
        assertDoesNotThrow(
                () ->
                        reservations.createPublic(
                                map(
                                        "name",
                                        "C",
                                        "phone",
                                        "0901000003",
                                        "startsAt",
                                        start.plusSeconds(5400).toString(),
                                        "guests",
                                        4,
                                        "durationMinutes",
                                        60,
                                        "areaId",
                                        id(area))));
        var late =
                reservations.create(
                        map(
                                "customer",
                                map("name", "Late", "phone", "0901000004"),
                                "startsAt",
                                Instant.now().toString(),
                                "guests",
                                2,
                                "areaId",
                                id(area)),
                        reception,
                        false);
        late.setStatus(Reservation.Status.CONFIRMED);
        late.setStartsAt(Instant.now().minusSeconds(3600));
        assertTrue(reservations.expireNoShows() >= 1);
        assertEquals(Reservation.Status.NO_SHOW, late.getStatus());
        db.lock().setHoldMinutes(15);
        db.lock().setNoShowMinutes(30);
        db.lock().setBufferMinutes(0);
        var held =
                reservations.create(
                        map(
                                "customer",
                                map("name", "Held", "phone", "0901000006"),
                                "startsAt",
                                Instant.now().toString(),
                                "guests",
                                2,
                                "areaId",
                                id(area),
                                "tableId",
                                id(table(area, 2))),
                        reception,
                        false);
        held.setStatus(Reservation.Status.CONFIRMED);
        held.setStartsAt(Instant.now().minusSeconds(20 * 60));
        reservations.expireNoShows();
        assertEquals(Reservation.Status.CONFIRMED, held.getStatus(), "still waiting until no-show");
        assertNull(reservations.assignment(held), "table released after hold window");
        var pending =
                reservations.create(
                        map(
                                "customer",
                                map("name", "Ex", "phone", "0901000005"),
                                "startsAt",
                                start.plusSeconds(20000).toString(),
                                "guests",
                                1,
                                "areaId",
                                id(area)),
                        reception,
                        false);
        assertThrows(
                ApiException.class,
                () ->
                        run(
                                reception,
                                "type",
                                "request-exception",
                                "id",
                                id(pending),
                                "reason",
                                "Need approval"));
    }

    @Test
    void openingHoursEarlyCheckInAndOverlapConflicts() {
        assertArrayEquals(
                new int[] {600, 1320},
                ReservationWorkflowImpl.openingMinutes("Mở cửa 10:00 - 22:00 hằng ngày"));
        assertArrayEquals(
                new int[] {1020, 1560}, ReservationWorkflowImpl.openingMinutes("17h00-02h00"));
        assertNull(ReservationWorkflowImpl.openingMinutes("Liên hệ"));
        var reception = user(Role.RECEPTIONIST);
        var area = area("Hours");
        var t = table(area, 4);
        var day = LocalDate.now(ZoneId.of(db.lock().getTimezone())).plusDays(2).toString();
        db.lock().setOpeningHours("10:00 - 22:00");
        assertThrows(
                ApiException.class,
                () -> reservations.createPublic(hoursInput(day, "21:30", area)),
                "ends after closing");
        assertThrows(
                ApiException.class,
                () -> reservations.createPublic(hoursInput(day, "08:00", area)),
                "before opening");
        assertDoesNotThrow(() -> reservations.createPublic(hoursInput(day, "12:00", area)));
        db.lock().setOpeningHours(null);
        var future = staffBooking(reception, area, t, 3 * 3600, 120, "0902000002");
        run(reception, "type", "confirm", "id", id(future));
        assertThrows(
                ApiException.class,
                () -> run(reception, "type", "check-in", "id", id(future), "actualGuests", 2),
                "too early");
        var t2 = table(area, 4);
        var blocker = staffBooking(reception, area, t2, 600, 15, "0902000004");
        run(reception, "type", "confirm", "id", id(blocker));
        var early = staffBooking(reception, area, t2, 3000, 60, "0902000003");
        run(reception, "type", "confirm", "id", id(early));
        assertThrows(
                ApiException.class,
                () -> run(reception, "type", "check-in", "id", id(early), "actualGuests", 2),
                "seating now would overlap the next booking on this table");
    }

    @Test
    void largeWebGroupNeedsOneDayNotice() {
        var area = area("Group");
        table(area, 20);
        table(area, 20);
        db.lock().setOpeningHours(null);
        var soon = LocalDateTime.now(ZoneId.of(db.lock().getTimezone())).plusHours(3);
        var group = groupInput(soon, area, 20);
        assertThrows(ApiException.class, () -> reservations.createPublic(group));
        assertDoesNotThrow(() -> reservations.createPublic(groupInput(soon, area, 19)));
        assertDoesNotThrow(() -> reservations.createPublic(groupInput(soon.plusDays(2), area, 20)));
    }

    @Test
    void bookingWindowAllowsTheWholeLastDayOnEveryChannel() {
        var area = area("Window");
        var t = table(area, 4);
        table(area, 4);
        var reception = user(Role.RECEPTIONIST);
        var s = db.lock();
        s.setOpeningHours(null);
        s.setBookingWindowDays(7);
        var zone = ZoneId.of(s.getTimezone());
        var last = LocalDate.now(zone).plusDays(7);
        assertEquals(last, ReservationWorkflowImpl.lastBookableDate(s, Instant.now()));
        assertEquals(last.toString(), reservations.settings().get("lastBookableDate"));
        assertEquals(7, reservations.settings().get("bookingWindowDays"));
        s.setDepositRatePercent(100);
        assertEquals(100, reservations.settings().get("depositRatePercent"));

        var lastNight = groupInput(last.atTime(23, 0), area, 2);
        assertDoesNotThrow(() -> reservations.createPublic(lastNight));
        var tooFar = groupInput(last.plusDays(1).atTime(0, 30), area, 3);
        var web = assertThrows(ApiException.class, () -> reservations.createPublic(tooFar));
        assertEquals(400, web.getStatus().value());
        assertEquals("date", web.getField());
        assertTrue(
                web.getMessage().contains(last.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))));

        int beyond = (int) java.time.Duration.ofDays(9).toSeconds();
        var phone =
                assertThrows(
                        ApiException.class,
                        () -> staffBooking(reception, area, t, beyond, 60, "0905000001"));
        assertEquals("startsAt", phone.getField());

        var booking = staffBooking(reception, area, t, 3600, 60, "0905000002");
        var moved =
                map(
                        "customer",
                        map("name", "S", "phone", "0905000002"),
                        "startsAt",
                        Instant.now().plusSeconds(beyond).toString(),
                        "guests",
                        2,
                        "duration",
                        60,
                        "areaId",
                        id(area),
                        "tableId",
                        id(t));
        assertThrows(
                ApiException.class,
                () -> run(reception, "type", "edit", "id", id(booking), "input", moved));

        s.setBookingWindowDays(30);
        assertDoesNotThrow(() -> reservations.createPublic(tooFar));
        s.setBookingWindowDays(7);
    }

    @Test
    void closureTodayRejectsStaffBookingWithoutMutatingBookingsOrSessions() {
        var area = area("Closed today");
        var t = table(area, 4);
        var reception = user(Role.RECEPTIONIST);
        var settings = db.lock();
        settings.setOpeningHours(null);
        var today = LocalDate.now(ZoneId.of(settings.getTimezone()));
        var day = new ClosedDay();
        day.setStartDate(today);
        day.setEndDate(today);
        db.save(day);
        db.flush();
        var beforeBookings = db.query(Reservation.class, "from Reservation").size();
        var beforeSessions = db.query(TableSession.class, "from TableSession").size();
        var input =
                map(
                        "customer",
                        map("name", "Guest", "phone", "0906000099"),
                        "startsAt",
                        Instant.now().plusSeconds(600).toString(),
                        "guests",
                        2,
                        "duration",
                        60,
                        "areaId",
                        id(area),
                        "tableId",
                        id(t));
        var error =
                assertThrows(
                        ApiException.class, () -> run(reception, "type", "create", "input", input));
        assertEquals(400, error.getStatus().value());
        assertEquals("startsAt", error.getField());
        assertTrue(error.getMessage().contains("Nhà hàng nghỉ ngày"));
        assertEquals(beforeBookings, db.query(Reservation.class, "from Reservation").size());
        assertEquals(beforeSessions, db.query(TableSession.class, "from TableSession").size());
        assertEquals(TableStatus.AVAILABLE, t.getStatus());
    }

    @Test
    void closedDaysBlockEveryChannelIndependentlyOfTheOnlineSwitch() {
        var area = area("Closed");
        var t = table(area, 4);
        table(area, 4);
        var reception = user(Role.RECEPTIONIST);
        var s = db.lock();
        s.setOpeningHours(null);
        s.setBookingWindowDays(30);
        s.setOnlineReservations(true);
        var zone = ZoneId.of(s.getTimezone());
        var closed = LocalDate.now(zone).plusDays(3);
        var day = new ClosedDay();
        day.setStartDate(closed);
        day.setEndDate(closed.plusDays(1));
        day.setReason("Nghỉ lễ");
        db.save(day);
        db.flush();

        var web =
                assertThrows(
                        ApiException.class,
                        () -> reservations.createPublic(groupInput(closed.atTime(19, 0), area, 2)));
        assertEquals(400, web.getStatus().value());
        assertEquals("date", web.getField());
        assertTrue(web.getMessage().contains("Nghỉ lễ"), web.getMessage());
        assertThrows(
                ApiException.class,
                () ->
                        reservations.createPublic(
                                groupInput(closed.plusDays(1).atTime(12, 0), area, 3)));
        assertDoesNotThrow(
                () ->
                        reservations.createPublic(
                                groupInput(closed.plusDays(2).atTime(19, 0), area, 4)));

        int toClosed =
                (int)
                        java.time.Duration.between(Instant.now(), closed.atTime(19, 0).atZone(zone))
                                .toSeconds();
        var phone =
                assertThrows(
                        ApiException.class,
                        () -> staffBooking(reception, area, t, toClosed, 60, "0906000001"));
        assertEquals("startsAt", phone.getField());
        var booking = staffBooking(reception, area, t, 3600, 60, "0906000002");
        var moved =
                map(
                        "customer",
                        map("name", "S", "phone", "0906000002"),
                        "startsAt",
                        closed.atTime(19, 0).atZone(zone).toInstant().toString(),
                        "guests",
                        2,
                        "duration",
                        60,
                        "areaId",
                        id(area),
                        "tableId",
                        id(t));
        var originalStart = booking.getStartsAt();
        var originalCount = db.query(Reservation.class, "from Reservation").size();
        assertThrows(
                ApiException.class,
                () -> run(reception, "type", "edit", "id", id(booking), "input", moved));
        assertEquals(originalStart, booking.getStartsAt());
        moved.put("counter", true);
        var counter =
                assertThrows(
                        ApiException.class, () -> run(reception, "type", "create", "input", moved));
        assertEquals("startsAt", counter.getField());
        assertEquals(originalCount, db.query(Reservation.class, "from Reservation").size());
        s.setOpeningHours("17:00 - 03:00");
        var midnight = groupInput(closed.atStartOfDay(), area, 2);
        assertThrows(ApiException.class, () -> reservations.createPublic(midnight));
        midnight.put("startsAt", closed.atStartOfDay(zone).toInstant().toString());
        assertThrows(ApiException.class, () -> reservations.createPublic(midnight));
        s.setOpeningHours(null);

        @SuppressWarnings("unchecked")
        var listed = (List<Map<String, Object>>) reservations.settings().get("closedDays");
        assertTrue(
                listed.stream()
                        .anyMatch(
                                d ->
                                        closed.toString().equals(d.get("startDate"))
                                                && "Nghỉ lễ".equals(d.get("reason"))));

        s.setOnlineReservations(false);
        var off =
                assertThrows(
                        ApiException.class,
                        () ->
                                reservations.createPublic(
                                        groupInput(closed.plusDays(2).atTime(20, 0), area, 5)));
        assertEquals(409, off.getStatus().value());
        var t2 = table(area, 4);
        assertDoesNotThrow(() -> staffBooking(reception, area, t2, 7200, 60, "0906000003"));
        s.setOnlineReservations(true);
        db.remove(day);
        assertDoesNotThrow(
                () -> reservations.createPublic(groupInput(closed.atTime(19, 0), area, 6)));
        s.setBookingWindowDays(7);
    }

    @Test
    void overlappingWebBookingOnOnePhoneIsRefused() {
        var area = area("Dup");
        table(area, 4);
        table(area, 4);
        db.lock().setOpeningHours(null);
        var at = LocalDateTime.now(ZoneId.of(db.lock().getTimezone())).plusDays(2).withHour(19);
        var original = groupInput(at, area, 2);
        original.put("phone", "0903111222");
        var first = reservations.createPublic(original);
        long before = db.query(Reservation.class, "from Reservation r").size();

        var again = groupInput(at.plusMinutes(30), area, 2);
        again.put("phone", "+84 903 111 222");
        var e = assertThrows(ApiException.class, () -> reservations.createPublic(again));
        assertEquals(409, e.getStatus().value());
        assertEquals("duplicate", e.getField());
        assertFalse(e.getMessage().contains(first.get("code").toString()));
        assertEquals(before, db.query(Reservation.class, "from Reservation r").size());

        var later = groupInput(at.plusHours(3), area, 2);
        later.put("phone", "0903111222");
        assertDoesNotThrow(() -> reservations.createPublic(later));
        // There is no way around it: the old confirm flag no longer lets a second booking through.
        again.put("confirmDuplicate", true);
        assertThrows(ApiException.class, () -> reservations.createPublic(again));
        // A cancelled booking frees its slot.
        reservations.cancelPublic(
                Map.of("code", first.get("code"), "phone", "0903111222", "reason", "Đổi lịch"));
        assertDoesNotThrow(() -> reservations.createPublic(again));
    }

    Map<String, Object> groupInput(LocalDateTime at, Area area, int guests) {
        var time = at.format(DateTimeFormatter.ofPattern("HH:mm"));
        var input = new HashMap<>(hoursInput(at.toLocalDate().toString(), time, area));
        input.put("guests", guests);
        input.put("phone", "09030000" + guests);
        return input;
    }

    // Mirrors the web slot grid: every 30 minutes, last slot 120 minutes before closing.
    @Test
    void webSlotGridMatchesServerOpeningHoursCheck() {
        var area = area("Slots");
        for (int i = 0; i < 6; i++) table(area, 4);
        var day = LocalDate.now(ZoneId.of(db.lock().getTimezone())).plusDays(2);
        db.lock().setOpeningHours("10:00 - 23:00");
        assertDoesNotThrow(() -> reservations.createPublic(slotInput(day, "10:00", area, 1)));
        assertDoesNotThrow(() -> reservations.createPublic(slotInput(day, "21:00", area, 2)));
        assertThrows(
                ApiException.class,
                () -> reservations.createPublic(slotInput(day, "21:30", area, 3)));
        assertThrows(
                ApiException.class,
                () -> reservations.createPublic(slotInput(day, "09:30", area, 4)));

        db.lock().setOpeningHours("17:00-02:00");
        var next = day.plusDays(1);
        assertDoesNotThrow(() -> reservations.createPublic(slotInput(next, "00:00", area, 5)));
        assertThrows(
                ApiException.class,
                () -> reservations.createPublic(slotInput(next, "00:30", area, 6)));
        db.lock().setOpeningHours(null);
    }

    @Test
    void weeklyHoursLimitBookingsPerWeekday() {
        var area = area("Weekly");
        for (int i = 0; i < 6; i++) table(area, 4);
        var zone = ZoneId.of(db.lock().getTimezone());
        var day = LocalDate.now(zone).plusDays(2);
        var dow = day.getDayOfWeek();
        String[] week = new String[7];
        java.util.Arrays.fill(week, "10:00-22:00");
        week[dow.getValue() - 1] = "off"; // the booking day is a weekly day off
        week[dow.plus(1).getValue() - 1] = "17:00-02:00"; // the next day closes after midnight
        db.lock().setOpeningHours("10:00 - 22:00");
        db.lock().setWeeklyHours(String.join(";", week));
        try {
            var closed =
                    assertThrows(
                            ApiException.class,
                            () -> reservations.createPublic(slotInput(day, "12:00", area, 1)));
            assertTrue(closed.getMessage().contains("hằng tuần"), closed.getMessage());

            var next = day.plusDays(1);
            assertThrows(
                    ApiException.class,
                    () -> reservations.createPublic(slotInput(next, "12:00", area, 2)),
                    "before the late opening");
            assertDoesNotThrow(() -> reservations.createPublic(slotInput(next, "23:30", area, 3)));
            // 00:00 the morning after still belongs to the 17:00-02:00 shift.
            assertDoesNotThrow(
                    () -> reservations.createPublic(slotInput(next.plusDays(1), "00:00", area, 4)));
            assertThrows(
                    ApiException.class,
                    () -> reservations.createPublic(slotInput(next.plusDays(1), "00:30", area, 5)));

            var settings = reservations.settings();
            @SuppressWarnings("unchecked")
            var weekly = (List<Map<String, Object>>) settings.get("weeklyHours");
            assertEquals(false, weekly.get(dow.getValue() - 1).get("open"));
            assertEquals(1020, weekly.get(dow.plus(1).getValue() - 1).get("openMinutes"));
            assertEquals(1560, weekly.get(dow.plus(1).getValue() - 1).get("closeMinutes"));
            assertEquals(600, settings.get("openMinutes"));
            assertEquals(1560, settings.get("closeMinutes"));
        } finally {
            db.lock().setWeeklyHours(null);
            db.lock().setOpeningHours(null);
        }
    }

    Map<String, Object> slotInput(LocalDate day, String time, Area area, int n) {
        var input = new HashMap<>(hoursInput(day.toString(), time, area));
        input.put("phone", "090400000" + n);
        input.put("durationMinutes", 120);
        return input;
    }

    Map<String, Object> hoursInput(String day, String time, Area area) {
        return map(
                "name",
                "N",
                "phone",
                "0902000001",
                "date",
                day,
                "time",
                time,
                "guests",
                2,
                "areaId",
                id(area));
    }

    Reservation staffBooking(
            Employee actor,
            Area area,
            RestaurantTable t,
            int inSeconds,
            int duration,
            String phone) {
        return reservations.create(
                map(
                        "customer",
                        map("name", "S", "phone", phone),
                        "startsAt",
                        Instant.now().plusSeconds(inSeconds).toString(),
                        "guests",
                        2,
                        "duration",
                        duration,
                        "areaId",
                        id(area),
                        "tableId",
                        id(t)),
                actor,
                false);
    }

    @Test
    void reservationInputErrorsExposeFieldsOverHttp() throws Exception {
        db.lock().setOpeningHours(null);
        db.lock().setOnlineReservations(true);
        var area = area("Validation");
        table(area, 200);
        var staff = user(Role.RECEPTIONIST);
        var day = LocalDate.now(ZoneId.of(db.lock().getTimezone())).plusDays(2).toString();
        for (boolean web : List.of(true, false)) {
            var cases = new LinkedHashMap<String, Object>();
            cases.put("name", "");
            cases.put("phone", "abc");
            cases.put("email", "invalid");
            cases.put("date", "2026-99-99");
            cases.put("time", "99:00");
            cases.put("startsAt", "invalid");
            cases.put("guests", 0);
            cases.put(web ? "durationMinutes" : "duration", 14);
            cases.put(web ? "note" : "notes", "x".repeat(1001));
            cases.put("occasion", "x".repeat(151));
            cases.put("specialRequests", "x".repeat(256));
            cases.put(web ? "items" : "preorder", "invalid");
            for (var invalid : cases.entrySet()) {
                var input = hoursInput(day, "12:00", area);
                input.put(invalid.getKey(), invalid.getValue());
                if (!web) {
                    input.put(
                            "customer",
                            map("name", input.remove("name"), "phone", input.remove("phone")));
                }
                assertFieldError(
                        web ? null : staff,
                        web ? input : map("type", "create", "input", input),
                        invalid.getKey());
            }
        }
        var booking = staffBooking(staff, area, table(area, 4), 1800, 120, "0902000099");
        assertFieldError(staff, map("type", "assign", "id", id(booking), "tableId", ""), "tableId");
        assertFieldError(staff, map("type", "cancel", "id", id(booking), "reason", ""), "reason");
        booking.setStatus(Reservation.Status.CONFIRMED);
        assertFieldError(
                staff,
                map("type", "check-in", "id", id(booking), "actualGuests", 0),
                "actualGuests");
        assertEquals(Reservation.Status.CONFIRMED, booking.getStatus());
    }

    void cancelWithApproval(Employee reception, Reservation r, String reason) {
        run(reception, "type", "cancel", "id", id(r), "reason", reason);
        var request = cancelRequest(r);
        billing.decide(request.getId(), true, "Đồng ý hủy", user(Role.MANAGER));
    }

    ApprovalRequest cancelRequest(Reservation r) {
        return db.query(
                        ApprovalRequest.class,
                        "from ApprovalRequest a where a.type=?1 and a.targetId=?2 order by a.createdAt desc",
                        ApprovalRequest.Type.RESERVATION,
                        r.getId())
                .getFirst();
    }

    @Test
    void receptionCancelOnlyAsksAndTheBookingStaysUntilAManagerApproves() {
        var reception = user(Role.RECEPTIONIST);
        var area = area("Cancel approval");
        var booking = staffBooking(reception, area, table(area, 4), 1800, 120, "0902000101");
        booking.setStatus(Reservation.Status.CONFIRMED);

        run(reception, "type", "cancel", "id", id(booking), "reason", "Khách báo hủy");

        assertEquals(Reservation.Status.CONFIRMED, booking.getStatus(), "not cancelled yet");
        var request = cancelRequest(booking);
        assertEquals(ApprovalRequest.Status.PENDING, request.getStatus());
        assertEquals(reception.getId(), request.getRequestedBy().getId());
        assertTrue(
                db.query(
                                Notification.class,
                                "from Notification n where n.kind='RESERVATION_CANCEL_REQUEST'"
                                        + " and n.audienceRole=?1",
                                Role.MANAGER)
                        .stream()
                        .anyMatch(n -> n.getBody().contains(booking.getCode())));
        var again =
                assertThrows(
                        ApiException.class,
                        () ->
                                run(reception, "type", "cancel", "id", id(booking), "reason", "Lại"));
        assertEquals(HttpStatus.CONFLICT, again.getStatus(), "one pending request per booking");
    }

    @Test
    void managerApprovalCancelsTheBookingAndTellsReception() {
        var reception = user(Role.RECEPTIONIST);
        var manager = user(Role.MANAGER);
        var area = area("Cancel approved");
        var booking = staffBooking(reception, area, table(area, 4), 1800, 120, "0902000102");
        booking.setStatus(Reservation.Status.CONFIRMED);
        run(reception, "type", "cancel", "id", id(booking), "reason", "Khách báo hủy");

        billing.decide(cancelRequest(booking).getId(), true, "Đồng ý hủy", manager);

        assertEquals(Reservation.Status.CANCELLED, booking.getStatus());
        assertEquals(ApprovalRequest.Status.APPROVED, cancelRequest(booking).getStatus());
        assertTrue(hasKind(reception, "staff", "notifications", "REQUEST_DECIDED"));
    }

    @Test
    void managerRejectingKeepsTheBookingAndReceptionCanAskAgain() {
        var reception = user(Role.RECEPTIONIST);
        var area = area("Cancel rejected");
        var booking = staffBooking(reception, area, table(area, 4), 1800, 120, "0902000103");
        booking.setStatus(Reservation.Status.CONFIRMED);
        run(reception, "type", "cancel", "id", id(booking), "reason", "Khách báo hủy");

        billing.decide(cancelRequest(booking).getId(), false, "Khách đã cọc", user(Role.MANAGER));

        assertEquals(Reservation.Status.CONFIRMED, booking.getStatus());
        run(reception, "type", "cancel", "id", id(booking), "reason", "Hỏi lại");
        assertEquals(ApprovalRequest.Status.PENDING, cancelRequest(booking).getStatus());
    }

    @Test
    void theGuestStillCancelsDirectlyWithoutApproval() {
        var area = area("Guest cancel");
        table(area, 4);
        var created = reservations.createPublic(webBooking(area, "0902000104", List.of()));
        var booking = byCode(created.get("code").toString());

        reservations.cancelPublic(
                map("code", booking.getCode(), "phone", "0902000104", "reason", "Bận"));

        assertEquals(Reservation.Status.CANCELLED, booking.getStatus());
    }
    void assertFieldError(Employee staff, Map<String, Object> body, String field) throws Exception {
        var request =
                MockMvcRequestBuilders.post(
                                staff == null
                                        ? "/api/v1/reservations"
                                        : "/api/v1/workspaces/staff/commands")
                        .contentType("application/json")
                        .content(
                                new tools.jackson.databind.ObjectMapper().writeValueAsString(body));
        if (staff != null) {
            request.with(
                    org.springframework.security.test.web.servlet.request
                            .SecurityMockMvcRequestPostProcessors.jwt()
                            .jwt(j -> j.subject(id(staff))));
        }
        mvc.perform(request)
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                                .isBadRequest())
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                        "$.field")
                                .value(field))
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                        "$.detail")
                                .isNotEmpty());
    }

    MenuItem dish(String price) {
        var category = new MenuCategory();
        category.setName("Deposit " + UUID.randomUUID());
        db.save(category);
        var item = new MenuItem();
        item.setName("Cua");
        item.setCategory(category);
        item.setPrice(new java.math.BigDecimal(price));
        return db.save(item);
    }

    Map<String, Object> webBooking(Area area, String phone, List<Map<String, Object>> items) {
        return map(
                "name",
                "Cọc",
                "phone",
                phone,
                "startsAt",
                Instant.now().plusSeconds(86400).toString(),
                "guests",
                2,
                "areaId",
                id(area),
                "items",
                items);
    }

    @Test
    void preorderedWebBookingsNeedHalfDepositBeforeConfirmation() {
        var reception = user(Role.RECEPTIONIST);
        var area = area("Deposit");
        table(area, 4);
        db.lock().setBankAccountNumber("0123456789");
        db.lock().setDepositRatePercent(50);
        var crab = dish("300001");
        var view =
                reservations.createPublic(
                        webBooking(
                                area,
                                "0905000001",
                                List.of(map("dishId", id(crab), "quantity", 2))));
        @SuppressWarnings("unchecked")
        var deposit = (Map<String, Object>) view.get("deposit");
        assertEquals(new java.math.BigDecimal("300001"), deposit.get("amount"), "50% of 600002");
        assertEquals(
                "COC " + view.get("code").toString().replace("-", ""), deposit.get("reference"));
        assertNull(deposit.get("bank"), "online deposits no longer expose a static account");
        assertNull(deposit.get("payos"), "no payOS link before reception approves");
        assertNull(deposit.get("dueAt"));
        var r = byCode(view.get("code").toString());
        assertTrue(r.awaitingDeposit());

        // Approval asks for the deposit by mail; the booking waits for the money.
        run(reception, "type", "confirm", "id", id(r));
        assertEquals(Reservation.Status.PENDING, r.getStatus());
        @SuppressWarnings("unchecked")
        var asked = (Map<String, Object>) reservations.publicView(r).get("deposit");
        @SuppressWarnings("unchecked")
        var link = (Map<String, Object>) asked.get("payos");
        assertNotNull(link.get("checkoutUrl"), "customer pays through the payOS link");
        assertNotNull(link.get("qrCode"));
        org.mockito.Mockito.verify(mailer)
                .send(
                        org.mockito.ArgumentMatchers.eq(r),
                        org.mockito.ArgumentMatchers.eq(
                                "Đặt bàn đã được duyệt, vui lòng chuyển cọc"),
                        org.mockito.ArgumentMatchers.contains("300.001đ"),
                        org.mockito.ArgumentMatchers.eq("Thanh toán cọc"),
                        org.mockito.ArgumentMatchers.eq((String) link.get("checkoutUrl")),
                        org.mockito.ArgumentMatchers.eq((String) link.get("qrCode")));
        assertThrows(ApiException.class, () -> run(reception, "type", "confirm", "id", id(r)));
        // Reception can send the same link again by email.
        r.setEmail(null);
        assertThrows(
                ApiException.class,
                () ->
                        reservations.command(
                                "deposit-link", map("id", id(r), "mail", true), reception));
        r.setEmail("khach@test.example");
        reservations.command("deposit-link", map("id", id(r), "mail", true), reception);
        org.mockito.Mockito.verify(mailer, org.mockito.Mockito.times(2))
                .send(
                        org.mockito.ArgumentMatchers.eq(r),
                        org.mockito.ArgumentMatchers.eq(
                                "Đặt bàn đã được duyệt, vui lòng chuyển cọc"),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.eq((String) link.get("checkoutUrl")),
                        org.mockito.ArgumentMatchers.any());

        payDeposit(r);
        assertNotNull(r.depositPaidAt());
        run(reception, "type", "confirm", "id", id(r));
        assertEquals(Reservation.Status.CONFIRMED, r.getStatus());
        org.mockito.Mockito.verify(mailer)
                .send(
                        org.mockito.ArgumentMatchers.eq(r),
                        org.mockito.ArgumentMatchers.eq("Đặt bàn đã được xác nhận"),
                        org.mockito.ArgumentMatchers.contains("đã ghi nhận tiền cọc 300.001đ"));
        @SuppressWarnings("unchecked")
        var paid = (Map<String, Object>) reservations.publicView(r).get("deposit");
        assertNull(paid.get("payos"), "payOS link hidden once paid");

        var plain = reservations.createPublic(webBooking(area, "0905000002", List.of()));
        assertNull(plain.get("deposit"), "no preorder, no deposit");
    }

    @Test
    void paidDepositIsNeverRefundedWhoeverCancels() throws Exception {
        var reception = user(Role.RECEPTIONIST);
        var area = area("Deposit policy");
        table(area, 4);
        var items = List.of(map("dishId", id(dish("200000")), "quantity", 1));
        var byGuest =
                byCode(
                        reservations
                                .createPublic(webBooking(area, "0905000004", items))
                                .get("code")
                                .toString());
        var byStaff =
                byCode(
                        reservations
                                .createPublic(webBooking(area, "0905000005", items))
                                .get("code")
                                .toString());
        payDeposit(byGuest);
        payDeposit(byStaff);

        reservations.cancelPublic(
                map("code", byGuest.getCode(), "phone", "0905000004", "reason", "Bận"));
        cancelWithApproval(reception, byStaff, "Bếp sự cố");

        for (var r : List.of(byGuest, byStaff)) {
            org.mockito.Mockito.verify(mailer)
                    .send(
                            org.mockito.ArgumentMatchers.eq(r),
                            org.mockito.ArgumentMatchers.any(),
                            org.mockito.ArgumentMatchers.contains("không được hoàn lại"));
        }
    }

    @Test
    void receptionCannotRejectABookingWhoseDepositWasReceived() {
        var reception = user(Role.RECEPTIONIST);
        var area = area("Paid reject");
        table(area, 4);
        var items = List.of(map("dishId", id(dish("200000")), "quantity", 1));
        var paid =
                byCode(
                        reservations
                                .createPublic(webBooking(area, "0905000006", items))
                                .get("code")
                                .toString());
        var unpaid =
                byCode(
                        reservations
                                .createPublic(webBooking(area, "0905000007", items))
                                .get("code")
                                .toString());
        payDeposit(paid);

        var e =
                assertThrows(
                        ApiException.class,
                        () ->
                                run(
                                        reception, "type", "reject", "id", id(paid), "reason",
                                        "Hết bàn"));
        assertEquals(409, e.getStatus().value());
        assertEquals(Reservation.Status.PENDING, paid.getStatus());

        run(reception, "type", "reject", "id", id(unpaid), "reason", "Hết bàn");
        assertEquals(Reservation.Status.REJECTED, unpaid.getStatus());
    }

    @Test
    void webBookingEmailsOnlyOnceReceptionConfirms() {
        var reception = user(Role.RECEPTIONIST);
        var area = area("Confirm email");
        table(area, 4);
        var view = reservations.createPublic(webBooking(area, "0905000003", List.of()));
        var r = byCode(view.get("code").toString());
        org.mockito.Mockito.verify(mailer, org.mockito.Mockito.never())
                .send(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
        run(reception, "type", "confirm", "id", id(r));
        org.mockito.Mockito.verify(mailer)
                .send(
                        org.mockito.ArgumentMatchers.eq(r),
                        org.mockito.ArgumentMatchers.eq("Đặt bàn đã được xác nhận"),
                        org.mockito.ArgumentMatchers.contains("Hẹn gặp quý khách tại"));
    }

    @Test
    void unpaidDepositsAreCancelledAfterTheWindow() {
        var area = area("Deposit expiry");
        table(area, 4);
        var view =
                reservations.createPublic(
                        webBooking(
                                area,
                                "0905000003",
                                List.of(map("dishId", id(dish("100000")), "quantity", 1))));
        var r = byCode(view.get("code").toString());
        r.setDepositDueAt(Instant.now().minusSeconds(1));
        reservations.expireNoShows();
        assertEquals(Reservation.Status.CANCELLED, r.getStatus());
        assertFalse(
                db.query(
                                Notification.class,
                                "from Notification n where n.kind = ?1",
                                "DEPOSIT_EXPIRED")
                        .isEmpty());
    }

    @Test
    void bookingWithoutTableWarnsReceptionOnceThenGetsTheFirstFreedTable() {
        var area = area("No table soon");
        var only = table(area, 4);
        var broken = table(area, 4);
        var reception = user(Role.RECEPTIONIST);
        db.lock().setBufferMinutes(0);
        String start = Instant.now().plusSeconds(20 * 60).toString();
        var holder =
                reservations.create(
                        map(
                                "customer",
                                map("name", "Holder", "phone", "0907000001"),
                                "startsAt",
                                start,
                                "guests",
                                4,
                                "areaId",
                                id(area),
                                "tableId",
                                id(only)),
                        reception,
                        false);
        var waiting =
                reservations.create(
                        map(
                                "customer",
                                map("name", "Waiting", "phone", "0907000002"),
                                "startsAt",
                                start,
                                "guests",
                                4,
                                "areaId",
                                id(area)),
                        reception,
                        false);
        // Reception's booking took the other table and was confirmed at once; that table then
        // breaks, so the booking is left PENDING with no table, as when none was free.
        broken.setStatus(TableStatus.OUT_OF_SERVICE);
        db.remove(reservations.assignment(waiting));
        db.flush();
        waiting.setStatus(Reservation.Status.PENDING);

        reservations.expireNoShows();
        reservations.expireNoShows();
        assertNull(reservations.assignment(waiting));
        assertEquals(1, notifications("NO_TABLE_SOON", waiting).size(), "warned once");

        reservations.command("cancel", map("id", id(holder), "reason", "Đổi lịch"), null);
        reservations.expireNoShows();
        assertEquals(only, reservations.assignment(waiting).getTable());
        assertEquals(1, notifications("TABLE_AUTO_ASSIGNED", waiting).size());
    }

    List<Notification> notifications(String kind, Reservation r) {
        return db.query(
                Notification.class,
                "from Notification n where n.kind = ?1 and n.body like ?2",
                kind,
                r.getCode() + "%");
    }

    @Test
    void publicEndpointsAreRateLimited() throws Exception {
        int last = 0;
        for (int i = 0; i < 25; i++) {
            last =
                    mvc.perform(
                                    MockMvcRequestBuilders.post("/api/v1/reservations/lookup")
                                            .with(
                                                    r -> {
                                                        r.setRemoteAddr("10.9.9.9");
                                                        return r;
                                                    })
                                            .contentType("application/json")
                                            .content(
                                                    "{\"code\":\"RS-X\",\"phone\":\"0900000000\"}"))
                            .andReturn()
                            .getResponse()
                            .getStatus();
        }
        assertEquals(429, last);
    }
}
