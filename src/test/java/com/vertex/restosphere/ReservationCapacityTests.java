package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;
import static org.junit.jupiter.api.Assertions.*;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.ReservationWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lỗi #8: đơn có chọn khu phải tính cả đơn "không chọn khu" chưa gán bàn, tức là không được vượt
 * sức chứa cả nhà hàng.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ReservationCapacityTests {
    @Autowired WorkspaceStore db;
    @Autowired ReservationWorkflow reservations;

    Employee reception;
    Area area;
    Instant startsAt;

    @BeforeEach
    void setUp() {
        reception = new Employee();
        reception.setEmail(UUID.randomUUID() + "@test.example");
        reception.setFullName("RECEPTIONIST");
        reception.setPasswordHash("unused");
        reception.setRole(Role.RECEPTIONIST);
        db.save(reception);
        area = new Area();
        area.setName("Capacity " + UUID.randomUUID());
        db.save(area);
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("C-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(10);
        t.setStatus(TableStatus.AVAILABLE);
        db.save(t);
        var s = db.lock();
        s.setOpeningHours(null);
        s.setBookingWindowDays(365);
        s.setGroupGuestThreshold(200);
        startsAt = Instant.now().plus(Duration.ofDays(30));
    }

    Reservation book(int guests, Area preferred) {
        Map<String, Object> input =
                map(
                        "customer",
                        map("name", "Khách " + guests, "phone", "09" + (10000000 + guests)),
                        "startsAt",
                        startsAt.toString(),
                        "guests",
                        guests,
                        "duration",
                        120,
                        "areaId",
                        preferred == null ? "" : id(preferred),
                        "counter",
                        true,
                        "notes",
                        "");
        return reservations.create(input, reception, false);
    }

    // Free seats in the whole restaurant for the test slot, before any booking of this test.
    int freeSeats() {
        long buffer = db.lock().getBufferMinutes();
        int capacity =
                db
                        .query(
                                RestaurantTable.class,
                                "from RestaurantTable t where t.area.active = true and"
                                        + " t.status<>?1",
                                TableStatus.OUT_OF_SERVICE)
                        .stream()
                        .mapToInt(RestaurantTable::getCapacity)
                        .sum();
        int booked =
                db
                        .query(
                                Reservation.class,
                                "from Reservation o where o.status in ?1 and o.startsAt<?2 and"
                                        + " o.endsAt>?3",
                                List.of(
                                        Reservation.Status.PENDING,
                                        Reservation.Status.CONFIRMED,
                                        Reservation.Status.ARRIVED,
                                        Reservation.Status.SEATED),
                                startsAt.plus(Duration.ofMinutes(120 + buffer)),
                                startsAt.minus(Duration.ofMinutes(buffer)))
                        .stream()
                        .mapToInt(Reservation::getGuestCount)
                        .sum();
        return capacity - booked;
    }

    // Leaves exactly `left` free seats with bookings that have no area and no table.
    void fillWithoutArea(int left) {
        int toBook = freeSeats() - left;
        assertTrue(toBook >= 0, "Test cần ít nhất " + left + " ghế trống");
        while (toBook > 0) {
            int guests = Math.min(toBook, 200);
            var filler = book(guests, null);
            // Staff bookings get a free table at once, which may be the one of the tested area
            db.query(ReservationTable.class, "from ReservationTable a where a.reservation=?1", filler)
                    .forEach(db::remove);
            toBook -= guests;
        }
    }

    @Test
    void areaBookingCountsUnassignedBookingsWithoutArea() {
        fillWithoutArea(5);
        // The area itself is empty (10 seats), but the restaurant has only 5 seats left.
        var e = assertThrows(ApiException.class, () -> book(10, area));
        assertEquals(409, e.getStatus().value());
        assertTrue(e.getMessage().contains("Nhà hàng đã kín chỗ"), e.getMessage());
        assertNotNull(book(5, area).getId());
    }

    @Test
    void bookingWithoutAreaStopsAtTotalCapacity() {
        fillWithoutArea(5);
        var e = assertThrows(ApiException.class, () -> book(6, null));
        assertEquals(409, e.getStatus().value());
        assertNotNull(book(5, null).getId());
    }

    @Test
    void areaBookingStillStopsAtAreaCapacity() {
        assertTrue(freeSeats() >= 10, "Test cần ít nhất 10 ghế trống");
        book(8, area);
        var e = assertThrows(ApiException.class, () -> book(3, area));
        assertEquals(409, e.getStatus().value());
        assertTrue(e.getMessage().contains("Khu vực đã kín chỗ"), e.getMessage());
    }

    // The web form's preview uses the same count as create, so an area it shows as free is
    // accepted on submit and one it shows as full is refused.
    Map<String, Object> availability(int guests, Map<String, Object> extra) {
        var local = startsAt.atZone(java.time.ZoneId.of(db.lock().getTimezone()));
        var input =
                new java.util.HashMap<String, Object>(
                        map(
                                "date",
                                local.toLocalDate().toString(),
                                "time",
                                local.toLocalTime().withSecond(0).withNano(0).toString(),
                                "guests",
                                guests,
                                "durationMinutes",
                                120));
        input.putAll(extra);
        return reservations.availability(input);
    }

    @SuppressWarnings("unchecked")
    boolean areaFull(Map<String, Object> result) {
        return ((List<Map<String, Object>>) result.get("areas"))
                .stream()
                        .filter(a -> id(area).equals(a.get("id")))
                        .findFirst()
                        .map(a -> (Boolean) a.get("full"))
                        .orElseThrow();
    }

    @Test
    void availabilityMarksAreaFullLikeCreate() {
        assertTrue(freeSeats() >= 10, "Test cần ít nhất 10 ghế trống");
        startsAt = startsAt.truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        book(8, area);
        assertFalse(areaFull(availability(2, Map.of())));
        assertTrue(areaFull(availability(3, Map.of())));
        assertThrows(ApiException.class, () -> book(3, area));
        assertNotNull(book(2, area).getId());
    }

    @Test
    void availabilityMarksEverythingFullWhenRestaurantIsFull() {
        startsAt = startsAt.truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        fillWithoutArea(5);
        var result = availability(6, Map.of());
        assertEquals(true, result.get("restaurantFull"));
        assertTrue(areaFull(result));
        assertEquals(false, availability(5, Map.of()).get("restaurantFull"));
    }

    @Test
    void availabilityIgnoresTheGuestsOwnBooking() {
        assertTrue(freeSeats() >= 10, "Test cần ít nhất 10 ghế trống");
        startsAt = startsAt.truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        var own = book(8, area);
        assertTrue(areaFull(availability(10, Map.of())));
        assertFalse(
                areaFull(availability(10, Map.of("code", own.getCode(), "phone", own.getPhone()))));
        // A wrong phone does not unlock someone else's seats.
        assertTrue(
                areaFull(availability(10, Map.of("code", own.getCode(), "phone", "0900000000"))));
    }

    // Sức chứa tối đa của khu = tổng ghế các bàn trong khu: nhóm lớn hơn bị chặn kể cả khi khu
    // trống, với lỗi gắn vào ô chọn khu; bản xem trước của form web báo tooSmall giống vậy.
    @Test
    void partyLargerThanAreaIsRefusedEvenWhenAreaIsEmpty() {
        assertTrue(freeSeats() >= 10, "Test cần ít nhất 10 ghế trống");
        startsAt = startsAt.truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        var e = assertThrows(ApiException.class, () -> book(11, area));
        assertEquals(400, e.getStatus().value());
        assertTrue(e.getMessage().contains("tối đa 10 khách"), e.getMessage());
        assertTrue(tooSmall(availability(11, Map.of())));
        assertFalse(tooSmall(availability(10, Map.of())));
        assertNotNull(book(10, area).getId());
    }

    @SuppressWarnings("unchecked")
    boolean tooSmall(Map<String, Object> result) {
        return ((List<Map<String, Object>>) result.get("areas"))
                .stream()
                        .filter(a -> id(area).equals(a.get("id")))
                        .findFirst()
                        .map(a -> (Boolean) a.get("tooSmall"))
                        .orElseThrow();
    }

    @Test
    @SuppressWarnings("unchecked")
    void settingsListAreaCapacityFromTables() {
        var areas = (List<Map<String, Object>>) reservations.settings().get("areas");
        var mine = areas.stream().filter(a -> id(area).equals(a.get("id"))).findFirst().orElseThrow();
        assertEquals(10, mine.get("capacity"));
        assertEquals(1, mine.get("tables"));
        var layout = (List<Map<String, Object>>) mine.get("layout");
        assertEquals(1, layout.size());
        assertEquals(10, layout.get(0).get("seats"));
    }
}
