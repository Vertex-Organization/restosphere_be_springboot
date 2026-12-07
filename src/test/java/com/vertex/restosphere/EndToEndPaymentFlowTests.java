package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;
import static org.junit.jupiter.api.Assertions.*;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.dto.request.CashierOpenShiftRequest;
import com.vertex.restosphere.dto.request.CashierPayosLinkRequest;
import com.vertex.restosphere.dto.request.KitchenItemRef;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.CashierPaymentService;
import com.vertex.restosphere.service.CashierShiftService;
import com.vertex.restosphere.service.KitchenService;
import com.vertex.restosphere.service.PayosPayments;
import com.vertex.restosphere.service.WorkspaceService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

/** Whole flows through the services, paying with the payOS simulator instead of real money. */
@SpringBootTest(properties = "spring.flyway.locations=classpath:db/migration")
@org.springframework.test.context.ActiveProfiles("dev")
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class EndToEndPaymentFlowTests {
    @Autowired WorkspaceStore db;
    @Autowired WorkspaceService workspace;
    @Autowired com.vertex.restosphere.service.WaiterTableService waiterTables;
    @Autowired KitchenService kitchen;
    @Autowired CashierShiftService shifts;
    @Autowired CashierPaymentService payments;
    @Autowired org.springframework.test.web.servlet.MockMvc mockMvc;

    void fakePaid(long code, PayosPayments.Outcome outcome) throws Exception {
        mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/api/dev/payos/fake-paid/{orderCode}", code))
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                                .isOk())
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                        "$.result")
                                .value(outcome.name()));
    }

    Employee user(Role role) {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName(role.name());
        u.setPasswordHash("unused");
        u.setRole(role);
        return db.save(u);
    }

    Area area() {
        var a = new Area();
        a.setName("E2E " + UUID.randomUUID());
        return db.save(a);
    }

    RestaurantTable table(Area area, int capacity) {
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("E-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(capacity);
        t.setStatus(TableStatus.AVAILABLE);
        return db.save(t);
    }

    MenuItem dish(String price) {
        var category = new MenuCategory();
        category.setName("Cat " + UUID.randomUUID());
        db.save(category);
        var menu = new MenuItem();
        menu.setName("Dish");
        menu.setCategory(category);
        menu.setPrice(new BigDecimal(price));
        return db.save(menu);
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> run(Employee who, Object... args) {
        return (Map<String, Object>) workspace.command(id(who), map(args)).get("data");
    }

    TableSession sessionOf(Reservation r) {
        return db.query(TableSession.class, "from TableSession s where s.reservation=?1", r)
                .getFirst();
    }

    @Test
    void draftOrderToKitchenToBillToPayosPaymentLeavesTheTableToBeCleaned() throws Exception {
        var reception = user(Role.RECEPTIONIST);
        var waiter = user(Role.WAITER);
        var cook = user(Role.KITCHEN);
        var cashier = user(Role.CASHIER);
        var area = area();
        var table = table(area, 4);
        var menu = dish("100000");

        var input =
                map(
                        "customer",
                        map("name", "Khach", "phone", "0909100001"),
                        "startsAt",
                        Instant.now().plusSeconds(3600).toString(),
                        "guests",
                        2,
                        "areaId",
                        id(area),
                        "tableId",
                        id(table),
                        "notes",
                        "");
        String reservation =
                workspace
                        .command(id(reception), map("type", "create", "input", input))
                        .get("reservationId")
                        .toString();
        run(reception, "type", "confirm", "id", reservation);
        run(reception, "type", "check-in", "id", reservation, "actualGuests", 2);
        var session = sessionOf(db.get(Reservation.class, reservation));
        run(waiter, "type", "accept", "sessionId", id(session));

        run(waiter, "type", "add-draft", "sessionId", id(session), "menuItemId", id(menu));
        var drafts =
                db.query(
                        OrderItem.class,
                        "from OrderItem i where i.order.session=?1 and i.status=?2",
                        session,
                        OrderItem.Status.DRAFT);
        assertEquals(1, drafts.size(), "the dish sits in a DRAFT cart first");
        assertEquals(
                new BigDecimal("0"),
                session.getBill().getSubtotal(),
                "a draft is not on the bill yet");

        run(waiter, "type", "submit", "sessionId", id(session));
        var item =
                db.query(OrderItem.class, "from OrderItem i where i.order.session=?1", session)
                        .getFirst();
        assertEquals(OrderItem.Status.SUBMITTED, item.getStatus());
        var ref = new KitchenItemRef(id(item), item.getVersion());
        kitchen.start(cook.getId(), List.of(ref));
        kitchen.complete(
                cook.getId(),
                List.of(
                        new KitchenItemRef(
                                id(item), db.get(OrderItem.class, id(item)).getVersion())));
        var cover = user(Role.WAITER);
        run(cover, "type", "serve", "sessionId", id(session), "itemId", id(item));
        var served = db.get(OrderItem.class, id(item));
        assertEquals(OrderItem.Status.SERVED, served.getStatus());
        assertEquals(cover.getId(), served.getServedBy().getId(), "who carried it out is recorded");
        assertNotNull(served.getServedAt());
        assertEquals(waiter.getId(), session.getWaiter().getId(), "the table keeps its own waiter");
        assertEquals(waiter.getId(), served.getOrder().getWaiter().getId(), "sender is unchanged");
        run(waiter, "type", "request-payment", "sessionId", id(session));

        var bill = session.getBill();
        assertEquals(new BigDecimal("100000"), bill.getTotal());
        shifts.open(cashier.getId(), new CashierOpenShiftRequest(BigDecimal.ZERO, null));
        var link =
                payments.createPayosLink(
                        cashier.getId(),
                        bill.getId(),
                        new CashierPayosLinkRequest(bill.getVersion()));
        assertTrue(link.created());
        assertEquals(Bill.Status.OPEN, bill.getStatus(), "a link alone does not pay the bill");

        var snapshot = workspace.load("staff", id(waiter));
        var snapshotBills = (List<Map<String, Object>>) snapshot.get("bills");
        var snapshotBill =
                snapshotBills.stream()
                        .filter(b -> id(bill).equals(b.get("id")))
                        .findFirst()
                        .orElseThrow();
        assertEquals(
                link.payment().qrCode(), ((Map<?, ?>) snapshotBill.get("payos")).get("qrCode"));
        var snapshotSessions = (List<Map<String, Object>>) snapshot.get("tableSessions");
        assertEquals(
                id(bill),
                snapshotSessions.stream()
                        .filter(s -> id(session).equals(s.get("id")))
                        .findFirst()
                        .orElseThrow()
                        .get("billId"));
        var code = link.payment().orderCode();
        fakePaid(code, PayosPayments.Outcome.COMPLETED);

        assertEquals(Bill.Status.PAID, bill.getStatus());
        assertEquals(TableSession.Status.CLOSED, session.getStatus());
        assertEquals(TableStatus.CLEANING, table.getStatus());
        assertEquals(
                Reservation.Status.COMPLETED, db.get(Reservation.class, reservation).getStatus());
        fakePaid(code, PayosPayments.Outcome.ALREADY_COMPLETED);

        assertThrows(
                ApiException.class,
                () -> waiterTables.open(waiter, List.of(table.getId()), 2, null),
                "nobody can open a table that is still being cleaned");

        run(waiter, "type", "clean", "sessionId", id(session), "confirmed", true);
        assertEquals(TableStatus.AVAILABLE, table.getStatus());
        var later = new TableSession();
        later.setTable(table);
        later.setBill(session.getBill());
        later.setWaiter(waiter);
        later.setGuestCount(2);
        later.setStartedAt(Instant.now().plusSeconds(1));
        later.setEndedAt(Instant.now().plusSeconds(2));
        later.setStatus(TableSession.Status.CLOSED);
        db.save(later);
        table.setStatus(TableStatus.CLEANING);
        assertThrows(
                ApiException.class,
                () -> run(waiter, "type", "clean", "sessionId", id(session), "confirmed", true));
        assertEquals(TableStatus.CLEANING, table.getStatus());
        run(waiter, "type", "clean", "sessionId", id(later), "confirmed", true);
        assertEquals(TableStatus.AVAILABLE, table.getStatus());
    }

    @Test
    void depositThenMultiTableCheckInGivesOneSharedBillThatCarriesTheDeposit() throws Exception {
        var reception = user(Role.RECEPTIONIST);
        var area = area();
        var first = table(area, 4);
        var second = table(area, 4);
        var menu = dish("200000");

        var input =
                map(
                        "customer",
                        map("name", "Doan", "phone", "0909200001"),
                        "startsAt",
                        Instant.now().plusSeconds(3600).toString(),
                        "guests",
                        6,
                        "areaId",
                        id(area),
                        "tableIds",
                        List.of(id(first), id(second)),
                        "preorder",
                        List.of(map("menuItemId", id(menu), "quantity", 1)),
                        "notes",
                        "");
        String reservationId =
                workspace
                        .command(id(reception), map("type", "create", "input", input))
                        .get("reservationId")
                        .toString();
        var reservation = db.get(Reservation.class, reservationId);
        assertTrue(reservation.awaitingDeposit());
        var link = reservation.livePayosPayment();
        assertNotNull(link, "a hotline booking gets its payOS link at once");

        fakePaid(link.getPayosOrderCode(), PayosPayments.Outcome.COMPLETED);
        assertEquals(Reservation.Status.CONFIRMED, reservation.getStatus());
        assertNull(link.getBill(), "until check-in the deposit belongs to the reservation");

        run(reception, "type", "check-in", "id", reservationId, "actualGuests", 6);

        var sessions =
                db.query(
                        TableSession.class,
                        "from TableSession s where s.reservation=?1",
                        reservation);
        assertEquals(2, sessions.size());
        var bill = sessions.getFirst().getBill();
        assertTrue(sessions.stream().allMatch(s -> s.getBill().getId().equals(bill.getId())));
        assertEquals(6, sessions.stream().mapToInt(TableSession::getGuestCount).sum());
        assertEquals(
                bill.getId(), link.getBill().getId(), "the deposit now rides on the shared bill");
        assertEquals(
                reservation.getDepositAmount(),
                db.query(
                                Payment.class,
                                "from Payment p where p.bill=?1 and p.status=?2",
                                bill,
                                Payment.Status.COMPLETED)
                        .getFirst()
                        .getAmount());
        assertEquals(TableStatus.OCCUPIED, first.getStatus());
        assertEquals(TableStatus.OCCUPIED, second.getStatus());
    }
}
