package com.vertex.restosphere;

import static org.junit.jupiter.api.Assertions.*;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.dto.request.TableMergeRequest;
import com.vertex.restosphere.dto.request.TableSplitRequest;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.TableChangeRequestService;
import com.vertex.restosphere.service.TableSessionService;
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

/** T6: merge/split need approval only when money is involved; otherwise the waiter does it. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class TableChangeApprovalRuleTests {
    @Autowired WorkspaceStore db;
    @Autowired BillingWorkflow billing;
    @Autowired TableChangeRequestService requests;
    @Autowired TableSessionService sessionsService;

    Employee waiter;
    Area area;

    Employee user(Role role) {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName(role.name());
        u.setPasswordHash("unused");
        u.setRole(role);
        return db.save(u);
    }

    RestaurantTable table(TableStatus status) {
        if (area == null) {
            area = new Area();
            area.setName("Rule " + UUID.randomUUID());
            db.save(area);
        }
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("R-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(4);
        t.setStatus(status);
        return db.save(t);
    }

    TableSession session() {
        waiter = waiter == null ? user(Role.WAITER) : waiter;
        var table = table(TableStatus.AVAILABLE);
        var bill = billing.open();
        var s = new TableSession();
        s.setBill(bill);
        bill.getSessions().add(s);
        s.setTable(table);
        s.setWaiter(waiter);
        s.setGuestCount(3);
        s.setStartedAt(Instant.now());
        table.setStatus(TableStatus.OCCUPIED);
        return db.save(s);
    }

    int rounds;

    OrderItem line(TableSession s, OrderItem.Status status) {
        var category = new MenuCategory();
        category.setName("Cat " + UUID.randomUUID());
        db.save(category);
        var menu = new MenuItem();
        menu.setName("Dish");
        menu.setCategory(category);
        menu.setPrice(new BigDecimal("100000"));
        db.save(menu);
        var o = new Order();
        o.setSession(s);
        o.setWaiter(waiter);
        o.setStatus(status == OrderItem.Status.DRAFT ? Order.Status.DRAFT : Order.Status.SUBMITTED);
        if (status != OrderItem.Status.DRAFT) {
            o.setRoundNumber(++rounds);
            o.setSubmittedAt(Instant.now());
        }
        db.save(o);
        var i = new OrderItem();
        i.setOrder(o);
        i.setMenuItem(menu);
        i.setItemName("Dish");
        i.setUnit("portion");
        i.setQuantity(new BigDecimal("2"));
        i.setUnitPrice(new BigDecimal("100000"));
        i.setStatus(status);
        db.save(i);
        billing.recalculate(s.getBill());
        return i;
    }

    TableSession withDish() {
        var s = session();
        line(s, OrderItem.Status.SERVED);
        return s;
    }

    long pendingRequests() {
        return db.query(
                        ApprovalRequest.class,
                        "from ApprovalRequest r where r.targetType='TABLE_SESSION'")
                .size();
    }

    @Test
    void mergeWithNoDishOnEitherTableHappensAtOnce() {
        var a = session();
        var b = session();

        var out = requests.requestMerge(waiter.getId(), a.getId(), new TableMergeRequest(b.getId(), null));

        assertTrue(out.executed());
        assertEquals(a.getBill().getId(), b.getBill().getId());
        assertEquals(a.getBill().getId(), out.billId());
        assertEquals(0, pendingRequests());
    }

    @Test
    void mergeWithADishOnOnlyOneTableHappensAtOnceInEitherDirection() {
        var a = withDish();
        var b = session();
        var c = session();
        var d = withDish();

        assertTrue(
                requests.requestMerge(waiter.getId(), a.getId(), new TableMergeRequest(b.getId(), null))
                        .executed());
        assertTrue(
                requests.requestMerge(waiter.getId(), c.getId(), new TableMergeRequest(d.getId(), null))
                        .executed());
        assertEquals(a.getBill().getId(), b.getBill().getId());
        assertEquals(c.getBill().getId(), d.getBill().getId());
        assertEquals(0, pendingRequests());
    }

    @Test
    void mergeWithDishesOnBothTablesWaitsForApproval() {
        var a = withDish();
        var b = withDish();

        var out = requests.requestMerge(waiter.getId(), a.getId(), new TableMergeRequest(b.getId(), null));

        assertFalse(out.executed());
        assertEquals(ApprovalRequest.Status.PENDING, out.status());
        assertNotEquals(a.getBill().getId(), b.getBill().getId());
        assertEquals(1, pendingRequests());
    }

    @Test
    void unsentOrCancelledDishesDoNotCountAsOrdered() {
        var a = session();
        var b = session();
        line(a, OrderItem.Status.DRAFT);
        line(a, OrderItem.Status.CANCELLED);
        line(b, OrderItem.Status.REJECTED);
        line(b, OrderItem.Status.VOIDED);

        assertTrue(
                requests.requestMerge(waiter.getId(), a.getId(), new TableMergeRequest(b.getId(), null))
                        .executed());
    }

    @Test
    void splitFromATableWithNoDishHappensAtOnce() {
        var a = session();
        var free = table(TableStatus.AVAILABLE);

        var out =
                requests.requestSplit(
                        waiter.getId(), a.getId(), new TableSplitRequest(free.getId(), 1, null, null));

        assertTrue(out.executed());
        assertEquals(TableStatus.OCCUPIED, free.getStatus());
        assertEquals(2, a.getGuestCount());
        assertEquals(0, pendingRequests());
        assertNotEquals(a.getBill().getId(), out.billId());
    }

    @Test
    void splitFromATableWithDishesWaitsForApproval() {
        var a = session();
        var item = line(a, OrderItem.Status.SERVED);
        var free = table(TableStatus.AVAILABLE);

        var out =
                requests.requestSplit(
                        waiter.getId(),
                        a.getId(),
                        new TableSplitRequest(
                                free.getId(),
                                1,
                                List.of(new SplitItemRequest(item.getId(), BigDecimal.ONE)),
                                null));

        assertFalse(out.executed());
        assertEquals(TableStatus.AVAILABLE, free.getStatus());
        assertEquals(3, a.getGuestCount());
        assertEquals(1, pendingRequests());
    }

    @Test
    void theDirectEndpointsLetAWaiterDoWhatNeedsNoApprovalAndRefuseTheRest() {
        var a = session();
        var b = session();
        var c = withDish();
        var d = withDish();
        var free = table(TableStatus.AVAILABLE);

        var merged = sessionsService.merge(waiter.getId(), a.getId(), b.getId());
        assertEquals(a.getBill().getId(), merged.billId());

        var blocked =
                assertThrows(
                        ApiException.class,
                        () -> sessionsService.merge(waiter.getId(), c.getId(), d.getId()));
        assertEquals(409, blocked.getStatus().value());
        assertNotEquals(c.getBill().getId(), d.getBill().getId());

        var split = sessionsService.split(waiter.getId(), a.getId(), free.getId(), List.of(), 1);
        assertEquals(TableStatus.OCCUPIED, free.getStatus());
        assertNotNull(split.billId());
        var busy = table(TableStatus.AVAILABLE);
        var refused =
                assertThrows(
                        ApiException.class,
                        () -> sessionsService.split(waiter.getId(), c.getId(), busy.getId(), List.of(), 1));
        assertEquals(409, refused.getStatus().value());
        assertEquals(TableStatus.AVAILABLE, busy.getStatus());
    }

    @Test
    void aWaiterStillCannotTouchAnotherWaitersTableAndTheBillRulesStillApply() {
        var a = session();
        var b = session();
        b.setWaiter(user(Role.WAITER));
        var c = session();
        var d = session();
        c.getBill().setDiscountValue(new BigDecimal("5"));

        assertEquals(
                403,
                assertThrows(
                                ApiException.class,
                                () ->
                                        requests.requestMerge(
                                                waiter.getId(),
                                                a.getId(),
                                                new TableMergeRequest(b.getId(), null)))
                        .getStatus()
                        .value());
        assertEquals(
                409,
                assertThrows(
                                ApiException.class,
                                () ->
                                        requests.requestMerge(
                                                waiter.getId(),
                                                c.getId(),
                                                new TableMergeRequest(d.getId(), null)))
                        .getStatus()
                        .value());
        assertNotEquals(a.getBill().getId(), b.getBill().getId());
        assertNotEquals(c.getBill().getId(), d.getBill().getId());
    }
}
