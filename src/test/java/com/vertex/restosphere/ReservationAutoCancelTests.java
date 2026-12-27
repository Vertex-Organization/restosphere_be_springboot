package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;
import static org.junit.jupiter.api.Assertions.*;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.ReservationWorkflow;
import com.vertex.restosphere.service.TableService;
import com.vertex.restosphere.service.WorkspaceService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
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

/** T3: a PENDING booking left unconfirmed past its time is cancelled and frees its table. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ReservationAutoCancelTests {
    @Autowired WorkspaceStore db;
    @Autowired WorkspaceService workspace;
    @Autowired ReservationWorkflow reservations;
    @Autowired TableService tables;

    Employee reception;
    Area area;
    RestaurantTable table;
    MenuItem crab;

    @BeforeEach
    void setUp() {
        reception = new Employee();
        reception.setEmail(UUID.randomUUID() + "@test.example");
        reception.setFullName("RECEPTIONIST");
        reception.setPasswordHash("unused");
        reception.setRole(Role.RECEPTIONIST);
        db.save(reception);
        area = new Area();
        area.setName("Auto " + UUID.randomUUID());
        db.save(area);
        table = new RestaurantTable();
        table.setArea(area);
        table.setCode("A-" + UUID.randomUUID().toString().substring(0, 8));
        table.setCapacity(4);
        table.setStatus(TableStatus.AVAILABLE);
        db.save(table);
        var s = db.lock();
        s.setOpeningHours(null);
        s.setBookingWindowDays(365);
        s.setDepositRatePercent(100);
        s.setGroupGuestThreshold(200);
        s.setNoShowMinutes(30);
        var category = new MenuCategory();
        category.setName("Cat " + UUID.randomUUID());
        db.save(category);
        crab = new MenuItem();
        crab.setName("Cua");
        crab.setCategory(category);
        crab.setPrice(new BigDecimal("100000"));
        db.save(crab);
    }

    Reservation book(List<Map<String, Object>> preorder) {
        var input =
                map(
                        "customer",
                        map("name", "Khach", "phone", "0908000077"),
                        "startsAt",
                        Instant.now().plusSeconds(3 * 86400L).toString(),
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

    /**
     * Reception's own booking without deposit is confirmed at once; one left PENDING (a web booking
     * not yet approved, or no free table) is what the auto-cancel is for.
     */
    Reservation pending(Reservation r) {
        assertEquals(Reservation.Status.CONFIRMED, r.getStatus());
        r.setStatus(Reservation.Status.PENDING);
        return r;
    }

    Reservation lateBy(Reservation r, int minutes) {
        r.setStartsAt(Instant.now().minusSeconds(minutes * 60L));
        return r;
    }

    List<Notification> cancelledNotices() {
        return db.query(
                Notification.class,
                "from Notification n where n.kind = ?1 and n.audienceRole = ?2",
                "RESERVATION_CANCELLED",
                Role.RECEPTIONIST);
    }

    @Test
    void pendingWithoutDepositPastNoShowTimeIsCancelledAndTheTableIsFreeAgain() {
        var r = lateBy(pending(book(List.of())), 31);
        assertEquals(Reservation.Status.PENDING, r.getStatus());
        assertThrows(
                ApiException.class,
                () -> tables.updateStatus(table.getId(), TableStatus.OUT_OF_SERVICE),
                "the unconfirmed booking still holds the table");
        int before = cancelledNotices().size();

        reservations.expireNoShows();

        assertEquals(Reservation.Status.CANCELLED, r.getStatus());
        assertEquals(before + 1, cancelledNotices().size(), "reception is told");
        assertTrue(
                cancelledNotices().stream().anyMatch(n -> n.getBody().contains("Quá giờ chưa xác nhận")));
        tables.updateStatus(table.getId(), TableStatus.OUT_OF_SERVICE);
    }

    @Test
    void pendingStillInsideTheWaitingTimeIsKept() {
        var r = lateBy(pending(book(List.of())), 29);

        reservations.expireNoShows();

        assertEquals(Reservation.Status.PENDING, r.getStatus());
    }

    @Test
    void pendingAwaitingDepositIsLeftToTheDepositExpiryFlow() {
        var r = book(List.of(map("menuItemId", id(crab), "quantity", 1)));
        assertTrue(r.awaitingDeposit());
        lateBy(r, 31);
        r.setDepositDueAt(Instant.now().plusSeconds(3600));

        reservations.expireNoShows();

        assertEquals(Reservation.Status.PENDING, r.getStatus());
    }

    @Test
    void pendingWithAPaidDepositIsNeverCancelledBlindly() {
        var r = book(List.of(map("menuItemId", id(crab), "quantity", 1)));
        var p = new Payment();
        p.setReservation(r);
        p.setAmount(r.getDepositAmount());
        p.setMethod(Payment.Method.PAYOS);
        p.setStatus(Payment.Status.COMPLETED);
        p.setPaidAt(Instant.now());
        db.save(p);
        r.getPayments().add(p);
        lateBy(r, 31);

        reservations.expireNoShows();

        assertEquals(Reservation.Status.PENDING, r.getStatus());
    }

    @Test
    void confirmedStillBecomesNoShowNotCancelled() {
        var r = book(List.of());
        workspace.command(id(reception), map("type", "confirm", "id", id(r)));
        assertEquals(Reservation.Status.CONFIRMED, r.getStatus());
        lateBy(r, 31);

        reservations.expireNoShows();

        assertEquals(Reservation.Status.NO_SHOW, r.getStatus());
    }
}
