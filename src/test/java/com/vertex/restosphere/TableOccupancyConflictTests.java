package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.id;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.ReservationTable;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.ReservationWorkflow;
import com.vertex.restosphere.service.WaiterTableService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

/** T18: a table with guests (or a held booking) is busy for auto-assignment and walk-ins. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class TableOccupancyConflictTests {
    @Autowired WorkspaceStore db;
    @Autowired ReservationWorkflow reservations;
    @Autowired WaiterTableService waiterTables;
    @Autowired BillingWorkflow billing;

    Employee waiter() {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName("Waiter");
        u.setPasswordHash("unused");
        u.setRole(Role.WAITER);
        return db.save(u);
    }

    Area area() {
        var a = new Area();
        a.setName("Occupancy " + UUID.randomUUID());
        return db.save(a);
    }

    RestaurantTable table(Area area, int capacity) {
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("O-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(capacity);
        t.setStatus(TableStatus.AVAILABLE);
        return db.save(t);
    }

    /** Walk-in guests already sitting at the table (open session, no reservation). */
    void seat(RestaurantTable table) {
        var session = new TableSession();
        session.setTable(table);
        var bill = billing.open();
        session.setBill(bill);
        bill.getSessions().add(session);
        session.setGuestCount(2);
        session.setStartedAt(Instant.now().minusSeconds(600));
        session.setStatus(TableSession.Status.OPEN);
        db.save(session);
        table.setStatus(TableStatus.OCCUPIED);
    }

    void confirm(Reservation r) {
        reservations.command(
                "confirm", java.util.Map.of("id", id(r)), db.get(Employee.class, id(receptionist())));
    }

    Employee receptionist() {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName("Reception");
        u.setPasswordHash("unused");
        u.setRole(Role.RECEPTIONIST);
        return db.save(u);
    }

    Reservation booking(Area area, int minutesAhead, int guests, Reservation.Status status) {
        var r = new Reservation();
        r.setCode("RS-" + UUID.randomUUID().toString().substring(0, 8));
        r.setCustomerName("Guest");
        r.setPhone("0900000001");
        r.setArea(area);
        r.setGuestCount(guests);
        r.setStartsAt(Instant.now().plusSeconds(minutesAhead * 60L));
        r.setEndsAt(r.getStartsAt().plusSeconds(120 * 60L));
        r.setSource(Reservation.Source.PHONE);
        r.setStatus(status);
        return db.save(r);
    }

    void holds(Reservation r, RestaurantTable table) {
        var a = new ReservationTable();
        a.setReservation(r);
        a.setTable(table);
        db.save(a);
    }

    @Test
    void autoAssignSkipsATableWithGuestsSittingAndTakesTheFreeOne() {
        var area = area();
        var busy = table(area, 2);
        var free = table(area, 4);
        seat(busy);
        var r = booking(area, 10, 2, Reservation.Status.PENDING);

        confirm(r);

        var assigned = reservations.assignments(r).stream().map(a -> id(a.getTable())).toList();
        assertEquals(List.of(id(free)), assigned);
    }

    @Test
    void autoAssignRefusesWhenTheOnlyTableHasGuestsSitting() {
        var area = area();
        var busy = table(area, 4);
        seat(busy);
        var r = booking(area, 10, 2, Reservation.Status.PENDING);

        assertThrows(ApiException.class, () -> confirm(r));
        assertTrue(reservations.assignments(r).isEmpty());
    }

    @Test
    void aTableStillBeingCleanedIsBusyForAnImminentBookingButFreeLaterOn() {
        var area = area();
        var cleaning = table(area, 4);
        cleaning.setStatus(TableStatus.CLEANING);
        var soon = booking(area, 10, 2, Reservation.Status.PENDING);
        var later = booking(area, 6 * 60, 2, Reservation.Status.PENDING);

        assertThrows(
                ApiException.class, () -> confirm(soon));
        confirm(later);
        assertEquals(1, reservations.assignments(later).size());
    }

    @Test
    void aWalkInCannotTakeATableHeldByAPendingBookingStartingSoon() {
        var area = area();
        var held = table(area, 4);
        holds(booking(area, 30, 2, Reservation.Status.PENDING), held);

        var e =
                assertThrows(
                        ApiException.class, () -> waiterTables.open(waiter(), List.of(held.getId()), 2, null));

        assertEquals(409, e.getStatus().value());
    }

    @Test
    void aPendingBookingFarInTheFutureDoesNotBlockAWalkIn() {
        var area = area();
        var held = table(area, 4);
        holds(booking(area, 6 * 60, 2, Reservation.Status.PENDING), held);

        waiterTables.open(waiter(), List.of(held.getId()), 2, null);

        assertEquals(TableStatus.OCCUPIED, held.getStatus());
    }
}