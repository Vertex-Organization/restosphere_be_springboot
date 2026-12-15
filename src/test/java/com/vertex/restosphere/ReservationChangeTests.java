package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.*;
import com.vertex.restosphere.service.impl.ReservationMailer;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

/** A guest changes their own web booking after a one-time code mailed to the booking's email. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ReservationChangeTests {
    @Autowired WorkspaceStore db;
    @Autowired ReservationWorkflow reservations;
    @Autowired ReservationChanges changes;
    @MockitoSpyBean ReservationMailer mailer;

    final List<String> mailed = new ArrayList<>();
    Area area;
    LocalDateTime at;

    @BeforeEach
    void setUp() {
        doAnswer(
                        call -> {
                            mailed.add(call.getArgument(1));
                            return true;
                        })
                .when(mailer)
                .sendChangeCode(any(), anyString(), anyInt());
        var s = db.lock();
        s.setOpeningHours(null);
        s.setOnlineReservations(true);
        area = new Area();
        area.setName("Change " + UUID.randomUUID());
        db.save(area);
        for (int i = 0; i < 2; i++) {
            var t = new RestaurantTable();
            t.setArea(area);
            t.setCode("C-" + UUID.randomUUID().toString().substring(0, 8));
            t.setCapacity(6);
            t.setStatus(TableStatus.AVAILABLE);
            db.save(t);
        }
        at = LocalDateTime.now(ZoneId.of(s.getTimezone())).plusDays(2).withHour(19).withMinute(0);
    }

    Map<String, Object> booking(String phone, String email) {
        return new HashMap<>(
                map(
                        "name",
                        "Khoa",
                        "phone",
                        phone,
                        "email",
                        email,
                        "date",
                        at.toLocalDate().toString(),
                        "time",
                        at.format(DateTimeFormatter.ofPattern("HH:mm")),
                        "guests",
                        2,
                        "areaId",
                        id(area),
                        "items",
                        List.of()));
    }

    Reservation byCode(Object code) {
        return db.query(Reservation.class, "from Reservation r where r.code = ?1", code).getFirst();
    }

    /** Asks for a code through the duplicate slot and returns a grant token. */
    String grant(Map<String, Object> slot) {
        var sent = changes.sendCode(slot);
        assertEquals(60L, ((Number) sent.get("resendAfterSeconds")).longValue());
        var verified = new HashMap<>(slot);
        verified.put("otp", mailed.getLast());
        return changes.verify(verified).get("token").toString();
    }

    @Test
    void guestChangesTheDuplicateBookingAfterTheMailedCode() {
        var input = booking("0911222333", "khoa.le@example.com");
        var created = reservations.createPublic(input);
        var slot = map("phone", "+84 911 222 333", "date", input.get("date"), "time", "19:30");

        var sent = changes.sendCode(slot);
        assertEquals("k***e@example.com", sent.get("email"));
        var again = assertThrows(ApiException.class, () -> changes.sendCode(slot));
        assertEquals(429, again.getStatus().value());

        var wrong = new HashMap<>(slot);
        wrong.put("otp", "000000".equals(mailed.getLast()) ? "111111" : "000000");
        var e = assertThrows(ApiException.class, () -> changes.verify(wrong));
        assertTrue(e.getMessage().contains("Còn 4 lần"));

        var right = new HashMap<>(slot);
        right.put("otp", mailed.getLast());
        var verified = changes.verify(right);
        String token = verified.get("token").toString();
        assertEquals(created.get("code"), ((Map<?, ?>) verified.get("reservation")).get("code"));

        var edit = booking("0000000000", "khoa.le@example.com");
        edit.put("token", token);
        edit.put("guests", 4);
        edit.put("time", "20:00");
        var view = changes.change(edit);
        assertEquals(4, view.get("guests"));
        assertEquals("20:00", view.get("time"));
        var r = byCode(created.get("code"));
        assertEquals("0911222333", r.getPhone(), "the phone never changes");
        var log =
                db.query(
                        AuditLog.class,
                        "from AuditLog h where h.targetId=?1 and h.action='guest-change'",
                        r.getId());
        assertTrue(log.getFirst().getDescription().contains("2 → 4 khách"));
        assertFalse(
                db.query(
                                Notification.class,
                                "from Notification n where n.kind='RESERVATION_CHANGED' and"
                                        + " n.body like ?1",
                                "%" + r.getCode() + "%")
                        .isEmpty());
        var spent = assertThrows(ApiException.class, () -> changes.change(edit));
        assertEquals(403, spent.getStatus().value());
    }

    @Test
    void bookingWithoutEmailCannotBeChangedOnline() {
        var input = booking("0911222334", "");
        reservations.createPublic(input);
        var slot = map("phone", "0911222334", "date", input.get("date"), "time", input.get("time"));
        var e = assertThrows(ApiException.class, () -> changes.sendCode(slot));
        assertTrue(e.getMessage().contains("không có email"));
    }

    @Test
    void paidBookingKeepsItsDayAndDishes() {
        var s = db.lock();
        s.setDepositRatePercent(50);
        var category = new MenuCategory();
        category.setName("Change " + UUID.randomUUID());
        db.save(category);
        var dish = new MenuItem();
        dish.setName("Cua");
        dish.setCategory(category);
        dish.setPrice(new BigDecimal("200000"));
        db.save(dish);
        var input = booking("0911222335", "paid@example.com");
        input.put("items", List.of(map("dishId", id(dish), "quantity", 1)));
        var r = byCode(reservations.createPublic(input).get("code"));
        var p = new Payment();
        p.setReservation(r);
        p.setAmount(r.getDepositAmount());
        p.setMethod(Payment.Method.PAYOS);
        p.setStatus(Payment.Status.COMPLETED);
        p.setPaidAt(Instant.now());
        db.save(p);
        r.getPayments().add(p);
        var slot = map("code", r.getCode(), "phone", "0911222335");

        var nextDay = new HashMap<>(input);
        nextDay.put("token", grant(slot));
        nextDay.put("date", at.toLocalDate().plusDays(1).toString());
        var day = assertThrows(ApiException.class, () -> changes.change(nextDay));
        assertEquals("date", day.getField());

        var moreFood = new HashMap<>(input);
        moreFood.put("token", nextDay.get("token"));
        moreFood.put("items", List.of(map("dishId", id(dish), "quantity", 2)));
        var food = assertThrows(ApiException.class, () -> changes.change(moreFood));
        assertEquals("items", food.getField());

        var later = new HashMap<>(input);
        later.put("token", nextDay.get("token"));
        later.put("time", "20:30");
        assertEquals("20:30", changes.change(later).get("time"));
    }

    @Test
    void changesStopTwoHoursBeforeArrivalAndAfterThreeTimes() {
        var input = booking("0911222336", "limit@example.com");
        var r = byCode(reservations.createPublic(input).get("code"));
        var slot = map("code", r.getCode(), "phone", "0911222336");
        for (int guests = 3; guests <= 5; guests++) {
            var edit = new HashMap<>(input);
            edit.put("token", grant(slot));
            edit.put("guests", guests);
            changes.change(edit);
            // The resend wait is per booking; a test does not wait 60 seconds.
            mailed.clear();
            forgetResendWait(r);
        }
        var fourth = assertThrows(ApiException.class, () -> changes.sendCode(slot));
        assertTrue(fourth.getMessage().contains("3 lần"));

        var soon =
                byCode(
                        reservations
                                .createPublic(booking("0911222337", "soon@example.com"))
                                .get("code"));
        soon.setStartsAt(Instant.now().plusSeconds(3600));
        soon.setEndsAt(soon.getStartsAt().plusSeconds(7200));
        var late =
                assertThrows(
                        ApiException.class,
                        () -> changes.sendCode(map("code", soon.getCode(), "phone", "0911222337")));
        assertTrue(late.getMessage().contains("2 giờ"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchByPhoneListsUpcomingFirstWithoutCodes() {
        var later = booking("0911222338", "a@example.com");
        later.put("date", at.toLocalDate().plusDays(1).toString());
        var laterCode = reservations.createPublic(later).get("code");
        var soonCode =
                reservations.createPublic(booking("0911222338", "a@example.com")).get("code");
        var earlier = booking("0911222338", "");
        earlier.put("time", "12:00");
        var past = byCode(reservations.createPublic(earlier).get("code"));
        past.setStartsAt(Instant.now().minusSeconds(86400));
        past.setEndsAt(past.getStartsAt().plusSeconds(7200));

        var byPhone =
                (List<Map<String, Object>>)
                        reservations.search(map("query", "+84911222338")).get("results");
        assertEquals(3, byPhone.size());
        assertEquals(id(byCode(soonCode)), byPhone.get(0).get("ref"));
        assertEquals(id(byCode(laterCode)), byPhone.get(1).get("ref"));
        assertEquals(false, byPhone.get(2).get("upcoming"));
        assertEquals(false, byPhone.get(2).get("changeable"));
        assertTrue(byPhone.get(0).get("code").toString().endsWith("-***"));
        assertEquals("Khoa", byPhone.get(0).get("name"));
        assertFalse(byPhone.get(0).containsKey("phone"));
        assertFalse(byPhone.get(0).containsKey("email"));

        var one =
                (List<Map<String, Object>>)
                        reservations
                                .search(map("query", soonCode.toString().toLowerCase()))
                                .get("results");
        assertEquals(1, one.size());
        assertEquals(soonCode, one.get(0).get("code"));
    }

    @Test
    void guestCancelsAfterTheMailedCode() {
        var r =
                byCode(
                        reservations
                                .createPublic(booking("0911222339", "c@example.com"))
                                .get("code"));
        var target = map("ref", id(r), "purpose", "cancel");
        changes.sendCode(target);
        var verify = new HashMap<>(target);
        verify.put("otp", mailed.getLast());
        String token = changes.verify(verify).get("token").toString();
        var cancelled = changes.cancel(map("token", token, "reason", "Bận đột xuất"));
        assertEquals(Reservation.Status.CANCELLED, cancelled.get("status"));
        @SuppressWarnings("unchecked")
        var found =
                ((List<Map<String, Object>>)
                                reservations.search(map("query", r.getCode())).get("results"))
                        .getFirst();
        assertEquals("Bận đột xuất", found.get("closedReason"), "lookup tells the guest why");
        assertNotNull(found.get("closedAt"));
        // Reception tells a guest's own cancellation apart from the restaurant's.
        var logs =
                db.query(AuditLog.class, "from AuditLog h where h.targetId=?1", r.getId()).stream()
                        .sorted(com.vertex.restosphere.mapper.ReservationMapper.HISTORY_ORDER)
                        .toList();
        @SuppressWarnings("unchecked")
        var history =
                (List<Map<String, Object>>)
                        staffMapper.toStaffMap(r, null, List.of(), logs).get("history");
        assertEquals("cancel", history.getLast().get("action"));
        assertEquals(false, history.getLast().get("byStaff"));
    }

    @Autowired com.vertex.restosphere.mapper.ReservationMapper staffMapper;

    @Autowired com.vertex.restosphere.service.impl.ReservationChangeCodes codes;

    void forgetResendWait(Reservation r) {
        codes.useClock(java.time.Clock.offset(codes.clock(), java.time.Duration.ofSeconds(61)));
    }

    @org.junit.jupiter.api.AfterEach
    void resetClock() {
        codes.useClock(java.time.Clock.systemUTC());
    }
}
