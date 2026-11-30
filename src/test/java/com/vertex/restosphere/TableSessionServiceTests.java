package com.vertex.restosphere;

import static org.junit.jupiter.api.Assertions.*;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.TableSessionService;
import com.vertex.restosphere.service.WaiterService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

/** Q&A 42–48: waiters request merge/split, a cashier or manager approves after re-checking. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class TableSessionServiceTests {
    @Autowired WorkspaceStore db;
    @Autowired BillingWorkflow billing;
    @Autowired TableSessionService service;
    @Autowired WaiterService waiterService;

    Employee waiter;
    Employee cashier;
    Area area;

    Employee user(Role role) {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName(role.name());
        u.setPasswordHash("unused");
        u.setRole(role);
        return db.save(u);
    }

    Employee ownWaiter() {
        waiter = waiter == null ? user(Role.WAITER) : waiter;
        return waiter;
    }

    Employee cashier() {
        cashier = cashier == null ? user(Role.CASHIER) : cashier;
        return cashier;
    }

    RestaurantTable table(TableStatus status) {
        if (area == null) {
            area = new Area();
            area.setName("Sessions " + UUID.randomUUID());
            db.save(area);
        }
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("S-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(4);
        t.setStatus(status);
        return db.save(t);
    }

    TableSession session(RestaurantTable table) {
        ownWaiter();
        var bill = billing.open();
        var s = new TableSession();
        s.setBill(bill);
        bill.getSessions().add(s);
        s.setTable(table);
        s.setWaiter(waiter);
        s.setGuestCount(2);
        s.setStartedAt(Instant.now());
        table.setStatus(TableStatus.OCCUPIED);
        return db.save(s);
    }

    OrderItem dish(TableSession s, String price, int round) {
        var category = new MenuCategory();
        category.setName("Cat " + UUID.randomUUID());
        db.save(category);
        var menu = new MenuItem();
        menu.setName("Dish");
        menu.setCategory(category);
        menu.setPrice(new BigDecimal(price));
        db.save(menu);
        var o = new Order();
        o.setSession(s);
        o.setWaiter(waiter);
        o.setStatus(Order.Status.SUBMITTED);
        o.setRoundNumber(round);
        o.setSubmittedAt(Instant.now());
        db.save(o);
        var i = new OrderItem();
        i.setOrder(o);
        i.setMenuItem(menu);
        i.setItemName("Dish");
        i.setUnit("portion");
        i.setQuantity(BigDecimal.ONE);
        i.setUnitPrice(new BigDecimal(price));
        i.setStatus(OrderItem.Status.SERVED);
        db.save(i);
        billing.recalculate(s.getBill());
        return i;
    }

    Payment deposit(TableSession s, String amount) {
        var r = new Reservation();
        r.setCode("RS-" + UUID.randomUUID().toString().substring(0, 8));
        r.setCustomerName("Cọc");
        r.setPhone("0900000000");
        r.setArea(area);
        r.setGuestCount(2);
        r.setStartsAt(Instant.now());
        r.setEndsAt(Instant.now().plusSeconds(3600));
        r.setSource(Reservation.Source.WEB);
        db.save(r);
        s.setReservation(r);
        var p = new Payment();
        p.setReservation(r);
        p.setBill(s.getBill());
        p.setAmount(new BigDecimal(amount));
        p.setMethod(Payment.Method.PAYOS);
        p.setStatus(Payment.Status.COMPLETED);
        p.setPaidAt(Instant.now());
        return db.save(p);
    }

    UUID approve(UUID requestId) {
        return service.decide(cashier().getId(), requestId, true, "").sessionId();
    }

    @Test
    void q42MergeWaitsForApprovalThenSharesOneBill() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        dish(a, "100000", 1);
        dish(b, "50000", 1);
        var oldBill = b.getBill();

        var pending = service.merge(waiter.getId(), a.getId(), b.getId());

        assertNotNull(pending.requestId());
        assertNotEquals(a.getBill().getId(), b.getBill().getId());
        assertEquals(Bill.Status.OPEN, oldBill.getStatus());

        approve(pending.requestId());

        assertEquals(a.getBill().getId(), b.getBill().getId());
        assertEquals(Bill.Status.VOIDED, oldBill.getStatus());
        assertEquals(new BigDecimal("150000"), a.getBill().getTotal());
        assertEquals(2, a.getBill().getSessions().size());
        var r = db.get(ApprovalRequest.class, pending.requestId().toString());
        assertEquals(ApprovalRequest.Status.APPROVED, r.getStatus());
    }

    @Test
    void q42ManagerCanAlsoApprove() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        var pending = service.merge(waiter.getId(), a.getId(), b.getId());

        service.decide(user(Role.MANAGER).getId(), pending.requestId(), true, "");

        assertEquals(a.getBill().getId(), b.getBill().getId());
    }

    @Test
    void q42OtherRolesCannotDecide() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        var pending = service.merge(waiter.getId(), a.getId(), b.getId());
        for (var role : List.of(Role.WAITER, Role.RECEPTIONIST, Role.KITCHEN)) {
            var e =
                    assertThrows(
                            ApiException.class,
                            () ->
                                    service.decide(
                                            user(role).getId(), pending.requestId(), true, ""));
            assertEquals(HttpStatus.FORBIDDEN, e.getStatus(), role.name());
        }
    }

    @Test
    void q43OnePendingRequestPerTable() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        var c = session(table(TableStatus.AVAILABLE));
        var item = dish(a, "100000", 1);
        service.merge(waiter.getId(), a.getId(), b.getId());

        assertThrows(ApiException.class, () -> service.merge(waiter.getId(), c.getId(), a.getId()));
        assertThrows(ApiException.class, () -> service.merge(waiter.getId(), b.getId(), c.getId()));
        var free = table(TableStatus.AVAILABLE);
        assertThrows(
                ApiException.class,
                () ->
                        service.split(
                                waiter.getId(), a.getId(), free.getId(), List.of(item.getId()), 1));
    }

    @Test
    void q43OrderingAllowedButPaymentRequestBlockedWhilePending() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        dish(a, "100000", 1);
        a.setAcceptedAt(Instant.now());
        service.merge(waiter.getId(), a.getId(), b.getId());

        var e =
                assertThrows(
                        ApiException.class, () -> waiterService.requestPayment(a.getId(), waiter));
        assertTrue(e.getMessage().contains("ghép/tách"), e.getMessage());
        assertEquals(TableSession.Status.OPEN, a.getStatus());
    }

    @Test
    void q43ItemsOrderedWhilePendingAreMergedToo() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        dish(a, "100000", 1);
        var pending = service.merge(waiter.getId(), a.getId(), b.getId());
        dish(b, "30000", 1);

        approve(pending.requestId());

        assertEquals(new BigDecimal("130000"), a.getBill().getTotal());
    }

    @Test
    void q44RejectNeedsReasonAndKeepsTablesUnchanged() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        var pending = service.merge(waiter.getId(), a.getId(), b.getId());

        assertThrows(
                ApiException.class,
                () -> service.decide(cashier().getId(), pending.requestId(), false, " "));
        service.decide(cashier().getId(), pending.requestId(), false, "Khách muốn trả riêng");

        assertNotEquals(a.getBill().getId(), b.getBill().getId());
        var r = db.get(ApprovalRequest.class, pending.requestId().toString());
        assertEquals(ApprovalRequest.Status.REJECTED, r.getStatus());
        assertEquals("Khách muốn trả riêng", r.getDecisionNote());
        var notified =
                db.query(
                        Notification.class,
                        "from Notification n where n.recipient=?1 and n.kind='REQUEST_DECIDED'",
                        waiter);
        assertEquals(1, notified.size());
        assertDoesNotThrow(() -> service.merge(waiter.getId(), a.getId(), b.getId()));
    }

    @Test
    void q44ApprovalRechecksConditions() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        var pending = service.merge(waiter.getId(), a.getId(), b.getId());
        b.setStatus(TableSession.Status.PAYMENT_REQUESTED);

        assertThrows(ApiException.class, () -> approve(pending.requestId()));
        assertNotEquals(a.getBill().getId(), b.getBill().getId());
    }

    @Test
    void q45SplitWaitsForApprovalThenMovesGuestsAndItems() {
        var a = session(table(TableStatus.AVAILABLE));
        var keep = dish(a, "100000", 1);
        var move = dish(a, "40000", 2);
        var free = table(TableStatus.AVAILABLE);

        var pending =
                service.split(waiter.getId(), a.getId(), free.getId(), List.of(move.getId()), 1);

        assertNotNull(pending.requestId());
        assertEquals(TableStatus.AVAILABLE, free.getStatus());
        assertEquals(a.getId(), move.getOrder().getSession().getId());

        var newSession = approve(pending.requestId());

        assertEquals(new BigDecimal("100000"), a.getBill().getTotal());
        assertEquals(TableStatus.OCCUPIED, free.getStatus());
        assertEquals(newSession, move.getOrder().getSession().getId());
        assertEquals(a.getId(), keep.getOrder().getSession().getId());
        var fresh = db.get(TableSession.class, newSession.toString());
        assertEquals(new BigDecimal("40000"), fresh.getBill().getTotal());
        assertEquals(1, fresh.getGuestCount());
        assertEquals(1, a.getGuestCount());
    }

    @Test
    void q45SplitNeedsGuestCountBetweenOneAndTotalMinusOne() {
        var a = session(table(TableStatus.AVAILABLE));
        var move = dish(a, "40000", 1);
        var free = table(TableStatus.AVAILABLE);
        for (int guests : new int[] {0, -1, 2, 3}) {
            assertThrows(
                    ApiException.class,
                    () ->
                            service.split(
                                    waiter.getId(),
                                    a.getId(),
                                    free.getId(),
                                    List.of(move.getId()),
                                    guests));
        }
        assertEquals(2, a.getGuestCount());
    }

    @Test
    void q45SplitRejectsBusyTableNoItemsAndForeignOrCancelledItems() {
        var a = session(table(TableStatus.AVAILABLE));
        var other = session(table(TableStatus.AVAILABLE));
        var mine = dish(a, "100000", 1);
        var foreign = dish(other, "1000", 1);
        var free = table(TableStatus.AVAILABLE);

        assertThrows(
                ApiException.class,
                () ->
                        service.split(
                                waiter.getId(),
                                a.getId(),
                                other.getTable().getId(),
                                List.of(mine.getId()),
                                1));
        assertThrows(
                ApiException.class,
                () -> service.split(waiter.getId(), a.getId(), free.getId(), List.of(), 1));
        assertThrows(
                ApiException.class,
                () ->
                        service.split(
                                waiter.getId(),
                                a.getId(),
                                free.getId(),
                                List.of(foreign.getId()),
                                1));
        mine.setStatus(OrderItem.Status.CANCELLED);
        assertThrows(
                ApiException.class,
                () ->
                        service.split(
                                waiter.getId(), a.getId(), free.getId(), List.of(mine.getId()), 1));
    }

    @Test
    void q45ApprovalFailsWhenTargetTableTakenOrItemCancelled() {
        var a = session(table(TableStatus.AVAILABLE));
        var move = dish(a, "40000", 1);
        var free = table(TableStatus.AVAILABLE);
        var pending =
                service.split(waiter.getId(), a.getId(), free.getId(), List.of(move.getId()), 1);
        free.setStatus(TableStatus.OCCUPIED);
        assertThrows(ApiException.class, () -> approve(pending.requestId()));

        free.setStatus(TableStatus.AVAILABLE);
        move.setStatus(OrderItem.Status.CANCELLED);
        assertThrows(ApiException.class, () -> approve(pending.requestId()));
        assertEquals(a.getId(), move.getOrder().getSession().getId());
    }

    @Test
    void q46MergedBillCarriesBothDeposits() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        dish(a, "100000", 1);
        dish(b, "100000", 1);
        var depositA = deposit(a, "30000");
        var depositB = deposit(b, "20000");

        approve(service.merge(waiter.getId(), a.getId(), b.getId()).requestId());

        assertEquals(a.getBill().getId(), depositA.getBill().getId());
        assertEquals(a.getBill().getId(), depositB.getBill().getId());
        assertEquals(new BigDecimal("50000"), billing.received(a.getBill()));
    }

    @Test
    void q46SplitLeavesDepositOnOriginalBill() {
        var a = session(table(TableStatus.AVAILABLE));
        dish(a, "100000", 1);
        var move = dish(a, "40000", 2);
        var deposit = deposit(a, "30000");
        var free = table(TableStatus.AVAILABLE);

        var newSession =
                approve(
                        service.split(
                                        waiter.getId(),
                                        a.getId(),
                                        free.getId(),
                                        List.of(move.getId()),
                                        1)
                                .requestId());

        assertEquals(a.getBill().getId(), deposit.getBill().getId());
        var fresh = db.get(TableSession.class, newSession.toString());
        assertEquals(BigDecimal.ZERO, billing.received(fresh.getBill()));
    }

    @Test
    void q47Q48OnlyWaitersCanRequest() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        var item = dish(a, "100000", 1);
        var free = table(TableStatus.AVAILABLE);
        for (var role : List.of(Role.RECEPTIONIST, Role.CASHIER, Role.MANAGER, Role.ADMIN)) {
            var staff = user(role);
            var merge =
                    assertThrows(
                            ApiException.class,
                            () -> service.merge(staff.getId(), a.getId(), b.getId()));
            assertEquals(HttpStatus.FORBIDDEN, merge.getStatus(), role.name());
            var split =
                    assertThrows(
                            ApiException.class,
                            () ->
                                    service.split(
                                            staff.getId(),
                                            a.getId(),
                                            free.getId(),
                                            List.of(item.getId()),
                                            1));
            assertEquals(HttpStatus.FORBIDDEN, split.getStatus(), role.name());
        }
        assertNotEquals(a.getBill().getId(), b.getBill().getId());
    }

    @Test
    void aWaiterCanOnlyMergeOrSplitSessionsTheyServe() {
        var mine = session(table(TableStatus.AVAILABLE));
        var item = dish(mine, "100000", 1);
        var free = table(TableStatus.AVAILABLE);
        var otherWaiter = user(Role.WAITER);
        var foreign = session(table(TableStatus.AVAILABLE));
        foreign.setWaiter(otherWaiter);

        var merge =
                assertThrows(
                        ApiException.class,
                        () -> service.merge(waiter.getId(), mine.getId(), foreign.getId()));
        assertEquals(HttpStatus.FORBIDDEN, merge.getStatus());
        var split =
                assertThrows(
                        ApiException.class,
                        () ->
                                service.split(
                                        otherWaiter.getId(),
                                        mine.getId(),
                                        free.getId(),
                                        List.of(item.getId()),
                                        1));
        assertEquals(HttpStatus.FORBIDDEN, split.getStatus());
    }

    @Test
    void waiterCannotMergeASharedBillContainingAnotherWaitersSession() {
        var target = session(table(TableStatus.AVAILABLE));
        var source = session(table(TableStatus.AVAILABLE));
        var foreign = session(table(TableStatus.AVAILABLE));
        foreign.setWaiter(user(Role.WAITER));
        foreign.getBill().getSessions().remove(foreign);
        foreign.setBill(source.getBill());
        source.getBill().getSessions().add(foreign);

        var error =
                assertThrows(
                        ApiException.class,
                        () -> service.merge(waiter.getId(), target.getId(), source.getId()));
        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
    }

    @Test
    void discountedBillsCannotBeMergedOrSplit() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        var item = dish(a, "100000", 1);
        a.getBill().setDiscountValue(new BigDecimal("5"));

        assertThrows(ApiException.class, () -> service.merge(waiter.getId(), a.getId(), b.getId()));
        assertThrows(ApiException.class, () -> service.merge(waiter.getId(), b.getId(), a.getId()));
        var free = table(TableStatus.AVAILABLE);
        assertThrows(
                ApiException.class,
                () ->
                        service.split(
                                waiter.getId(), a.getId(), free.getId(), List.of(item.getId()), 1));
    }

    @Test
    void billsWithCompletedOrPendingPaymentsCannotBeMergedOrSplit() {
        for (var status : List.of(Payment.Status.COMPLETED, Payment.Status.PENDING)) {
            var a = session(table(TableStatus.AVAILABLE));
            var b = session(table(TableStatus.AVAILABLE));
            var item = dish(a, "100000", 1);
            var p = new Payment();
            p.setBill(a.getBill());
            p.setAmount(new BigDecimal("1000"));
            p.setMethod(Payment.Method.PAYOS);
            p.setStatus(status);
            db.save(p);
            var free = table(TableStatus.AVAILABLE);
            assertThrows(
                    ApiException.class, () -> service.merge(waiter.getId(), a.getId(), b.getId()));
            assertThrows(
                    ApiException.class,
                    () ->
                            service.split(
                                    waiter.getId(),
                                    a.getId(),
                                    free.getId(),
                                    List.of(item.getId()),
                                    1));
        }
    }

    @Test
    void sessionsAwaitingPaymentCannotChange() {
        var a = session(table(TableStatus.AVAILABLE));
        var b = session(table(TableStatus.AVAILABLE));
        a.setStatus(TableSession.Status.PAYMENT_REQUESTED);
        assertThrows(ApiException.class, () -> service.merge(waiter.getId(), a.getId(), b.getId()));
    }
}
