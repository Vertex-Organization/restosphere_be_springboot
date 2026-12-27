package com.vertex.restosphere;

import static org.junit.jupiter.api.Assertions.*;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.dto.request.TableMergeRequest;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.mapper.BillMapper;
import com.vertex.restosphere.mapper.OrderMapper;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.TableChangeRequestService;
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
import org.springframework.transaction.annotation.Transactional;

/**
 * A merged bill has one representative table. Dishes ordered for the bill belong to the bill, not
 * to a table the waiter picks: they always land on the representative table.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class MergedBillRepresentativeTests {
    @Autowired WorkspaceStore db;
    @Autowired BillingWorkflow billing;
    @Autowired TableChangeRequestService requests;
    @Autowired WaiterService waiters;
    @Autowired com.vertex.restosphere.repository.OrderItemRepository orderItems;
    @Autowired TableSessionService tableSessions;
    @Autowired BillMapper bills;
    @Autowired OrderMapper orders;

    Employee waiter;
    Area area;
    MenuItem menu;
    long clock = 0;
    int rounds;

    Employee user(Role role) {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName(role.name());
        u.setPasswordHash("unused");
        u.setRole(role);
        return db.save(u);
    }

    RestaurantTable table() {
        if (area == null) {
            area = new Area();
            area.setName("Rep " + UUID.randomUUID());
            db.save(area);
        }
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("P-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(4);
        t.setStatus(TableStatus.OCCUPIED);
        return db.save(t);
    }

    TableSession session() {
        waiter = waiter == null ? user(Role.WAITER) : waiter;
        var bill = billing.open();
        var s = new TableSession();
        s.setBill(bill);
        bill.getSessions().add(s);
        s.setTable(table());
        s.setWaiter(waiter);
        s.setAcceptedAt(Instant.now());
        s.setGuestCount(2);
        // Distinct start times keep "the first table" well defined.
        s.setStartedAt(Instant.parse("2026-12-10T10:00:00Z").plusSeconds(++clock));
        return db.save(s);
    }

    MenuItem menu() {
        if (menu == null) {
            var category = new MenuCategory();
            category.setName("Cat " + UUID.randomUUID());
            db.save(category);
            menu = new MenuItem();
            menu.setName("Dish");
            menu.setCategory(category);
            menu.setPrice(new BigDecimal("100000"));
            db.save(menu);
        }
        return menu;
    }

    OrderItem dish(TableSession s, OrderItem.Status status) {
        var o = new Order();
        o.setSession(s);
        o.setWaiter(waiter);
        o.setStatus(Order.Status.SUBMITTED);
        o.setRoundNumber(++rounds);
        o.setSubmittedAt(Instant.now());
        db.save(o);
        var i = new OrderItem();
        i.setOrder(o);
        i.setMenuItem(menu());
        i.setItemName("Dish");
        i.setUnit("portion");
        i.setQuantity(BigDecimal.ONE);
        i.setUnitPrice(new BigDecimal("100000"));
        i.setStatus(status);
        db.save(i);
        billing.recalculate(s.getBill());
        return i;
    }

    void merge(TableSession target, TableSession source) {
        assertTrue(
                requests.requestMerge(
                                waiter.getId(),
                                target.getId(),
                                new TableMergeRequest(source.getId(), null))
                        .executed());
    }

    Object representativeTableId(TableSession s) {
        return bills.toMap(s.getBill(), List.of()).get("representativeTableId");
    }

    List<Order> ordersOf(TableSession s) {
        return db.query(Order.class, "from Order o where o.session=?1", s);
    }

    @Test
    void mergeDefaultsTheRepresentativeToTheTableThatHasDishes() {
        var empty = session();
        var served = session();
        dish(served, OrderItem.Status.SERVED);

        merge(empty, served);

        assertEquals(served.getTable().getId().toString(), representativeTableId(empty));
    }

    @Test
    void mergeWithoutDishesDefaultsTheRepresentativeToTheFirstTable() {
        var first = session();
        var second = session();

        merge(second, first);

        assertEquals(first.getTable().getId().toString(), representativeTableId(second));
        assertEquals(2, bills.toMap(first.getBill(), List.of()).get("tableCount"));
    }

    @Test
    void orderingFromAnyTableOfTheGroupGoesOnTheRepresentativeTable() {
        var first = session();
        var second = session();
        merge(first, second);

        waiters.addDraft(second.getId(), menu().getId(), waiter);
        waiters.submit(second.getId(), waiter);

        assertTrue(ordersOf(second).isEmpty());
        var sent = ordersOf(first);
        assertEquals(1, sent.size());
        var map = orders.toMap(sent.get(0), first.getBill(), List.of(), i -> List.of());
        assertEquals(first.getBill().getId().toString(), map.get("billId"));
    }

    @Test
    void theKitchenSeesTheRepresentativeTableForEveryDishOfTheGroup() {
        var first = session();
        var second = session();
        var older = dish(second, OrderItem.Status.SUBMITTED);
        merge(first, second);

        var map =
                orders.toMap(older.getOrder(), first.getBill(), List.of(older), i -> List.of());

        assertEquals(second.getTable().getCode(), map.get("tableCode"));
        assertEquals(second.getTable().getId().toString(), representativeTableId(first));
    }

    @Test
    void anyTableOfTheGroupCanServeAndCancelADishOfTheBill() {
        var first = session();
        var second = session();
        var ready = dish(first, OrderItem.Status.READY);
        var sent = dish(first, OrderItem.Status.SUBMITTED);
        merge(first, second);

        waiters.serve(second.getId(), ready.getId(), waiter);
        waiters.requestCancel(second.getId(), sent.getId(), null, waiter);

        assertEquals(OrderItem.Status.SERVED, ready.getStatus());
        // Bếp chưa nhận: món bị xóa khỏi đơn chứ không còn dòng "Đã hủy".
        assertTrue(orderItems.findById(sent.getId()).isEmpty());
    }

    @Test
    void theWaiterCanPickTheRepresentativeWhenMergingAndChangeItLater() {
        var first = session();
        var second = session();
        var third = session();
        assertTrue(
                requests.requestMerge(
                                waiter.getId(),
                                first.getId(),
                                new TableMergeRequest(
                                        second.getId(), null, second.getTable().getId()))
                        .executed());
        merge(first, third);
        assertEquals(second.getTable().getId().toString(), representativeTableId(first));

        waiters.addDraft(first.getId(), menu().getId(), waiter);
        tableSessions.changeRepresentative(waiter.getId(), first.getId(), third.getTable().getId());

        assertEquals(third.getTable().getId().toString(), representativeTableId(first));
        // The unsent cart follows the representative, so sending it still works.
        waiters.submit(first.getId(), waiter);
        assertEquals(1, ordersOf(third).size());
        assertTrue(ordersOf(second).isEmpty());
    }

    @Test
    void theRepresentativeMustBeATableOfTheGroup() {
        var first = session();
        var second = session();
        var outsider = session();
        merge(first, second);

        var error =
                assertThrows(
                        ApiException.class,
                        () ->
                                tableSessions.changeRepresentative(
                                        waiter.getId(),
                                        first.getId(),
                                        outsider.getTable().getId()));
        assertEquals(400, error.getStatus().value());
    }

    @Test
    void anotherWaiterCannotChangeTheRepresentative() {
        var first = session();
        var second = session();
        merge(first, second);
        var other = user(Role.WAITER);

        var error =
                assertThrows(
                        ApiException.class,
                        () ->
                                tableSessions.changeRepresentative(
                                        other.getId(), first.getId(), second.getTable().getId()));
        assertEquals(403, error.getStatus().value());
    }
}
