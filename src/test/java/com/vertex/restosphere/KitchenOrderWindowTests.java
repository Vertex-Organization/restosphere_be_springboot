package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.dto.response.KitchenOrderResponse;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.KitchenService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

/** T7: the kitchen board loads only open work and the last day, not every order ever sent. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class KitchenOrderWindowTests {
    @Autowired WorkspaceStore db;
    @Autowired BillingWorkflow billing;
    @Autowired KitchenService kitchen;

    Employee chef;
    Employee waiter;
    Area area;
    MenuItem menu;
    int rounds;

    @BeforeEach
    void setUp() {
        chef = user(Role.KITCHEN);
        waiter = user(Role.WAITER);
        area = new Area();
        area.setName("Win " + UUID.randomUUID());
        db.save(area);
        var category = new MenuCategory();
        category.setName("Cat " + UUID.randomUUID());
        db.save(category);
        menu = new MenuItem();
        menu.setName("Dish");
        menu.setCategory(category);
        menu.setPrice(new BigDecimal("100000"));
        db.save(menu);
    }

    Employee user(Role role) {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName(role.name());
        u.setPasswordHash("unused");
        u.setRole(role);
        return db.save(u);
    }

    TableSession session(TableSession.Status status) {
        var table = new RestaurantTable();
        table.setArea(area);
        table.setCode("W-" + UUID.randomUUID().toString().substring(0, 8));
        table.setCapacity(4);
        table.setStatus(TableStatus.AVAILABLE);
        db.save(table);
        var bill = billing.open();
        var s = new TableSession();
        s.setBill(bill);
        bill.getSessions().add(s);
        s.setTable(table);
        s.setWaiter(waiter);
        s.setGuestCount(2);
        s.setStartedAt(Instant.now().minus(Duration.ofDays(3)));
        s.setStatus(status);
        if (status == TableSession.Status.CLOSED) s.setEndedAt(Instant.now());
        return db.save(s);
    }

    /** One submitted order with one dish in {@code itemStatus}, sent {@code ago} ago. */
    Order order(TableSession s, Duration ago, OrderItem.Status itemStatus) {
        var o = new Order();
        o.setSession(s);
        o.setWaiter(waiter);
        o.setStatus(Order.Status.SUBMITTED);
        o.setRoundNumber(++rounds);
        o.setSubmittedAt(Instant.now().minus(ago));
        db.save(o);
        var i = new OrderItem();
        i.setOrder(o);
        i.setMenuItem(menu);
        i.setItemName("Dish");
        i.setUnit("portion");
        i.setQuantity(BigDecimal.ONE);
        i.setUnitPrice(new BigDecimal("100000"));
        i.setStatus(itemStatus);
        db.save(i);
        return o;
    }

    List<UUID> shown() {
        db.flush();
        return kitchen.listOrders(chef.getId(), null).stream()
                .map(KitchenOrderResponse::id)
                .toList();
    }

    @Test
    void ordersOfAnOpenSessionAreShownHoweverOld() {
        var open = session(TableSession.Status.OPEN);
        var old = order(open, Duration.ofDays(2), OrderItem.Status.SERVED);
        var fresh = order(open, Duration.ofMinutes(5), OrderItem.Status.SUBMITTED);

        assertThat(shown()).contains(old.getId(), fresh.getId());
    }

    @Test
    void aClosedSessionOlderThanADayWithNothingLeftToDoIsNotShown() {
        var closed = session(TableSession.Status.CLOSED);
        var hidden = new java.util.ArrayList<Order>();
        for (var done :
                List.of(
                        OrderItem.Status.SERVED,
                        OrderItem.Status.REJECTED,
                        OrderItem.Status.CANCELLED,
                        OrderItem.Status.VOIDED))
            hidden.add(order(closed, Duration.ofDays(2), done));

        assertThat(shown())
                .doesNotContainAnyElementsOf(hidden.stream().map(Order::getId).toList());
    }

    @Test
    void aClosedSessionIsStillShownForTheLastTwentyFourHours() {
        var closed = session(TableSession.Status.CLOSED);
        var recent = order(closed, Duration.ofHours(2), OrderItem.Status.SERVED);
        var justOver = order(closed, Duration.ofHours(25), OrderItem.Status.SERVED);

        var ids = shown();

        assertThat(ids).contains(recent.getId());
        assertThat(ids).doesNotContain(justOver.getId());
    }

    @Test
    void anOldOrderWithADishStillToCookOrCarryIsShownEvenInAClosedSession() {
        var closed = session(TableSession.Status.CLOSED);
        var waiting = order(closed, Duration.ofDays(3), OrderItem.Status.SUBMITTED);
        var cooking = order(closed, Duration.ofDays(3), OrderItem.Status.PREPARING);
        var ready = order(closed, Duration.ofDays(3), OrderItem.Status.READY);

        assertThat(shown()).contains(waiting.getId(), cooking.getId(), ready.getId());
    }
}
