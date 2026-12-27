package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;
import static org.junit.jupiter.api.Assertions.*;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.TableSessionService;
import com.vertex.restosphere.service.WorkspaceService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

/** A booking spread over several tables: one session per table, one close when the bill is paid. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class MultiTableReservationTests {
    @Autowired WorkspaceStore db;
    @Autowired WorkspaceService workspace;
    @Autowired BillingWorkflow billing;
    @Autowired TableSessionService sessionService;

    Employee reception;
    Area area;
    RestaurantTable first;
    RestaurantTable second;

    Employee user(Role role) {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName(role.name());
        u.setPasswordHash("unused");
        u.setRole(role);
        return db.save(u);
    }

    RestaurantTable table(int capacity) {
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("M-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(capacity);
        t.setStatus(TableStatus.AVAILABLE);
        return db.save(t);
    }

    void run(Object... args) {
        workspace.command(id(reception), map(args));
    }

    Reservation seatedBooking(int guests) {
        reception = user(Role.RECEPTIONIST);
        area = new Area();
        area.setName("Multi " + UUID.randomUUID());
        db.save(area);
        first = table(4);
        second = table(4);
        var input =
                map(
                        "customer",
                        map("name", "Group", "phone", "0907000001"),
                        "startsAt",
                        Instant.now().plusSeconds(3600).toString(),
                        "guests",
                        guests,
                        "duration",
                        120,
                        "areaId",
                        id(area),
                        "tableIds",
                        List.of(id(first), id(second)),
                        "notes",
                        "");
        String reservationId =
                workspace
                        .command(id(reception), map("type", "create", "input", input))
                        .get("reservationId")
                        .toString();
        run("type", "confirm", "id", reservationId);
        return db.get(Reservation.class, reservationId);
    }

    List<TableSession> sessionsOf(Reservation r) {
        return db.query(
                TableSession.class,
                "from TableSession s where s.reservation=?1 order by s.startedAt",
                r);
    }

    Payment deposit(Reservation r) {
        var p = new Payment();
        p.setReservation(r);
        p.setAmount(new BigDecimal("50000"));
        p.setMethod(Payment.Method.PAYOS);
        p.setStatus(Payment.Status.COMPLETED);
        p.setPaidAt(Instant.now());
        db.save(p);
        r.getPayments().add(p);
        return p;
    }

    void pay(Bill bill, String amount) {
        bill.setSubtotal(new BigDecimal(amount));
        bill.setTotal(new BigDecimal(amount));
        var p = new Payment();
        p.setBill(bill);
        p.setAmount(new BigDecimal(amount));
        p.setMethod(Payment.Method.PAYOS);
        p.setStatus(Payment.Status.COMPLETED);
        p.setPaidAt(Instant.now());
        db.save(p);
        db.flush();
        billing.settle(bill);
    }

    @Test
    void checkInOpensOneSessionPerTableAllSharingOneBillThatCarriesTheDeposit() {
        var r = seatedBooking(6);
        var deposit = deposit(r);

        run("type", "check-in", "id", id(r), "actualGuests", r.getGuestCount());

        var sessions = sessionsOf(r);
        assertEquals(2, sessions.size());
        assertTrue(sessions.stream().allMatch(s -> s.getWaiter() == null));
        assertThrows(
                ApiException.class,
                () -> run("type", "check-in", "id", id(r), "actualGuests", 6),
                "a second check-in must not open the tables again");
        assertEquals(Reservation.Status.SEATED, r.getStatus());
        assertEquals(
                List.of(first.getId(), second.getId()),
                sessions.stream().map(s -> s.getTable().getId()).toList());
        assertEquals(6, sessions.stream().mapToInt(TableSession::getGuestCount).sum());
        assertTrue(sessions.stream().allMatch(s -> s.getGuestCount() >= 1));
        assertEquals(sessions.get(0).getBill().getId(), sessions.get(1).getBill().getId());
        assertEquals(2, sessions.get(0).getBill().getSessions().size());
        assertEquals(sessions.get(0).getBill().getId(), deposit.getBill().getId());
        assertEquals(TableStatus.OCCUPIED, first.getStatus());
        assertEquals(TableStatus.OCCUPIED, second.getStatus());
    }

    @Test
    void guestsAreSplitByCapacityWithAtLeastOnePerTable() {
        var r = seatedBooking(5);

        run("type", "check-in", "id", id(r), "actualGuests", r.getGuestCount());

        var counts = sessionsOf(r).stream().map(TableSession::getGuestCount).toList();
        assertEquals(List.of(4, 1), counts);
    }

    @Test
    void checkInNeedsEveryAssignedTableToBeFree() {
        var r = seatedBooking(6);
        second.setStatus(TableStatus.CLEANING);

        assertThrows(
                ApiException.class, () -> run("type", "check-in", "id", id(r), "actualGuests", 6));

        assertTrue(sessionsOf(r).isEmpty());
        assertEquals(TableStatus.AVAILABLE, first.getStatus());
    }

    @Test
    void receptionCannotCreateWalkInGuestsAnymore() {
        var r = seatedBooking(6);
        var walkIn =
                map(
                        "customer",
                        map("name", "Khach", "phone", "0907000002"),
                        "startsAt",
                        Instant.now().toString(),
                        "guests",
                        2,
                        "areaId",
                        id(area),
                        "tableId",
                        id(first));
        var e =
                assertThrows(
                        ApiException.class,
                        () -> run("type", "create", "walkIn", true, "input", walkIn));
        assertEquals(403, e.getStatus().value());
        assertTrue(sessionsOf(r).isEmpty());
    }

    String pendingBooking(int guests) {
        var input =
                map(
                        "customer",
                        map("name", "Group", "phone", "0907000003"),
                        "startsAt",
                        Instant.now().plusSeconds(7200).toString(),
                        "guests",
                        guests,
                        "duration",
                        120,
                        "areaId",
                        id(area),
                        "notes",
                        "");
        return workspace
                .command(id(reception), map("type", "create", "input", input))
                .get("reservationId")
                .toString();
    }

    List<UUID> assignedTables(String reservationId) {
        return db
                .query(
                        ReservationTable.class,
                        "from ReservationTable a where a.reservation.id=?1",
                        UUID.fromString(reservationId))
                .stream()
                .map(a -> a.getTable().getId())
                .toList();
    }

    @Test
    void confirmCombinesFewestFreeTablesWhenNoSingleTableFits() {
        seatedBooking(6);
        var big = table(8);
        var mid = table(6);
        table(2);
        table(20).setStatus(TableStatus.OUT_OF_SERVICE);

        String id = pendingBooking(12);
        run("type", "confirm", "id", id);

        assertEquals(
                java.util.Set.of(big.getId(), mid.getId()),
                java.util.Set.copyOf(assignedTables(id)));
        assertEquals(Reservation.Status.CONFIRMED, db.get(Reservation.class, id).getStatus());
    }

    @Test
    void confirmPrefersTheSmallestSingleTable() {
        seatedBooking(6);
        table(10);
        var snug = table(8);
        table(2);

        String id = pendingBooking(7);
        run("type", "confirm", "id", id);

        assertEquals(List.of(snug.getId()), assignedTables(id));
    }

    @Test
    void confirmFailsWhenFreeTablesCannotSeatTheGroup() {
        seatedBooking(6);
        table(2);
        table(2);

        String id = pendingBooking(6);

        assertThrows(ApiException.class, () -> run("type", "confirm", "id", id));
        assertTrue(assignedTables(id).isEmpty());
    }

    @Test
    void payingTheSharedBillClosesEverySessionOfTheBooking() {
        var r = seatedBooking(6);
        run("type", "check-in", "id", id(r), "actualGuests", r.getGuestCount());
        var sessions = sessionsOf(r);
        var bill = sessions.get(0).getBill();

        pay(bill, "100000");

        assertEquals(Bill.Status.PAID, bill.getStatus());
        for (var s : sessions) {
            assertEquals(TableSession.Status.CLOSED, s.getStatus());
            assertNotNull(s.getEndedAt());
            assertEquals(TableStatus.CLEANING, s.getTable().getStatus());
        }
        assertEquals(Reservation.Status.COMPLETED, r.getStatus());
    }

    List<TableSession> checkedInGroup(int tables) {
        reception = user(Role.RECEPTIONIST);
        area = new Area();
        area.setName("Group " + UUID.randomUUID());
        db.save(area);
        var ids = new java.util.ArrayList<String>();
        for (int n = 0; n < tables; n++) ids.add(id(table(4)));
        var input =
                map(
                        "customer",
                        map("name", "Group", "phone", "0907000002"),
                        "startsAt",
                        Instant.now().plusSeconds(3600).toString(),
                        "guests",
                        tables * 2,
                        "duration",
                        120,
                        "areaId",
                        id(area),
                        "tableIds",
                        ids,
                        "notes",
                        "");
        String reservationId =
                workspace
                        .command(id(reception), map("type", "create", "input", input))
                        .get("reservationId")
                        .toString();
        run("type", "confirm", "id", reservationId);
        run("type", "check-in", "id", reservationId, "actualGuests", tables * 2);
        return sessionsOf(db.get(Reservation.class, reservationId));
    }

    @Test
    void oneAcceptTakesAllFiveTablesOfABookingWithTheSameTime() {
        var sessions = checkedInGroup(5);
        var waiter = user(Role.WAITER);

        workspace.command(
                id(waiter), map("type", "accept", "sessionId", id(sessions.get(2))));

        assertEquals(5, sessions.size());
        for (var s : sessions) assertEquals(waiter.getId(), s.getWaiter().getId());
        assertEquals(1, sessions.stream().map(TableSession::getAcceptedAt).distinct().count());
        var other = user(Role.WAITER);
        for (var s : sessions) {
            assertThrows(
                    ApiException.class,
                    () ->
                            workspace.command(
                                    id(other), map("type", "accept", "sessionId", id(s))));
        }
    }

    @Test
    void afterPaymentEveryTableOfAThreeTableBookingIsCleanedBackToAvailable() {
        var sessions = checkedInGroup(3);
        var waiter = user(Role.WAITER);
        workspace.command(id(waiter), map("type", "accept", "sessionId", id(sessions.getFirst())));

        pay(sessions.getFirst().getBill(), "100000");

        for (var s : sessions) assertEquals(TableStatus.CLEANING, s.getTable().getStatus());
        workspace.command(
                id(waiter),
                map(
                        "type",
                        "clean-tables",
                        "sessionIds",
                        sessions.stream().map(s -> id(s)).toList(),
                        "confirmed",
                        true));
        for (var s : sessions) assertEquals(TableStatus.AVAILABLE, s.getTable().getStatus());
    }
}
