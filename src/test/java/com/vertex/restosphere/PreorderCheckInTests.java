package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.ReservationWorkflow;
import com.vertex.restosphere.service.WaiterService;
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

/** T5: check-in turns the preorder into a ready-to-serve order; cancelled bookings drop it. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class PreorderCheckInTests {
    @Autowired WorkspaceStore db;
    @Autowired WorkspaceService workspace;
    @Autowired ReservationWorkflow reservations;
    @Autowired WaiterService waiters;
    @Autowired BillingWorkflow billing;

    Employee reception;
    Employee waiter;
    Area area;
    RestaurantTable first;
    RestaurantTable second;
    MenuItem crab;
    MenuItem soup;
    MenuItem salad;
    MenuItem tea;
    MenuItem pie;
    int bookings;

    @BeforeEach
    void setUp() {
        reception = staff(Role.RECEPTIONIST);
        waiter = staff(Role.WAITER);
        area = new Area();
        area.setName("Chk " + UUID.randomUUID());
        db.save(area);
        first = table("F");
        second = table("S");
        var s = db.lock();
        s.setOpeningHours(null);
        s.setBookingWindowDays(365);
        s.setDepositRatePercent(100);
        s.setGroupGuestThreshold(200);
        s.setNoShowMinutes(30);
        crab = dish("Cua", "100000");
        soup = dish("Canh", "50000");
        salad = dish("Goi", "30000");
        tea = dish("Tra", "20000");
        pie = dish("Banh", "40000");
    }

    /** Reception asks, a manager approves: only then is the booking really cancelled. */
    void cancelWithApproval(Reservation r, String reason) {
        workspace.command(id(reception), map("type", "cancel", "id", id(r), "reason", reason));
        var request =
                db.query(
                                ApprovalRequest.class,
                                "from ApprovalRequest a where a.type=?1 and a.targetId=?2",
                                ApprovalRequest.Type.RESERVATION,
                                r.getId())
                        .getFirst();
        billing.decide(request.getId(), true, "Đồng ý hủy", staff(Role.MANAGER));
    }

    Employee staff(Role role) {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName(role.name());
        u.setPasswordHash("unused");
        u.setRole(role);
        return db.save(u);
    }

    RestaurantTable table(String prefix) {
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode(prefix + "-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(4);
        t.setStatus(TableStatus.AVAILABLE);
        return db.save(t);
    }

    MenuItem dish(String name, String price) {
        var category = new MenuCategory();
        category.setName("Cat " + UUID.randomUUID());
        db.save(category);
        var menu = new MenuItem();
        menu.setName(name);
        menu.setCategory(category);
        menu.setPrice(new BigDecimal(price));
        return db.save(menu);
    }

    Map<String, Object> line(MenuItem item, int quantity) {
        return map("menuItemId", id(item), "quantity", quantity);
    }

    Reservation booking(int guests, List<RestaurantTable> tables, List<Map<String, Object>> preorder) {
        int n = ++bookings;
        var input =
                map(
                        "customer",
                        map("name", "Khach " + n, "phone", "09080002" + String.format("%02d", n)),
                        "startsAt",
                        Instant.now().plusSeconds((n + 2) * 86400L).toString(),
                        "guests",
                        guests,
                        "areaId",
                        id(area),
                        "tableIds",
                        tables.stream().map(t -> id(t)).toList(),
                        "preorder",
                        preorder);
        var created =
                workspace.command(id(reception), map("type", "create", "input", input))
                        .get("reservationId")
                        .toString();
        return db.get(Reservation.class, created);
    }

    /** CONFIRMED, deposit paid, and due in ten minutes so check-in is allowed. */
    Reservation confirmed(List<RestaurantTable> tables, int guests, List<Map<String, Object>> preorder) {
        var r = booking(guests, tables, preorder);
        if (r.getDepositAmount() != null) {
            var p = new Payment();
            p.setReservation(r);
            p.setAmount(r.getDepositAmount());
            p.setMethod(Payment.Method.PAYOS);
            p.setStatus(Payment.Status.COMPLETED);
            p.setPaidAt(Instant.now());
            db.save(p);
            r.getPayments().add(p);
        }
        workspace.command(id(reception), map("type", "confirm", "id", id(r)));
        assertThat(r.getStatus()).isEqualTo(Reservation.Status.CONFIRMED);
        r.setStartsAt(Instant.now().plusSeconds(600));
        return r;
    }

    Reservation confirmed(List<Map<String, Object>> preorder) {
        return confirmed(List.of(first), 2, preorder);
    }

    ReservationItem item(Reservation r, MenuItem menu) {
        return db.query(ReservationItem.class, "from ReservationItem i where i.reservation=?1", r)
                .stream()
                .filter(i -> i.getMenuItem().getId().equals(menu.getId()))
                .findFirst()
                .orElseThrow();
    }

    void checkIn(Reservation r, int guests) {
        db.flush();
        workspace.command(
                id(reception), map("type", "check-in", "id", id(r), "actualGuests", guests));
    }

    List<Order> ordersOf(Reservation r) {
        db.flush();
        return db.query(
                Order.class,
                "from Order o where o.session.reservation=?1 order by o.createdAt",
                r);
    }

    List<OrderItem> orderItemsOf(Reservation r) {
        db.flush();
        return db.query(
                OrderItem.class,
                "from OrderItem i where i.order.session.reservation=?1 order by i.createdAt, i.id",
                r);
    }

    OrderItem orderItem(Reservation r, MenuItem menu) {
        return orderItemsOf(r).stream()
                .filter(i -> i.getMenuItem().getId().equals(menu.getId()))
                .findFirst()
                .orElseThrow();
    }

    TableSession sessionAt(Reservation r, RestaurantTable table) {
        return db.query(
                        TableSession.class,
                        "from TableSession s where s.reservation=?1 and s.table=?2",
                        r,
                        table)
                .getFirst();
    }

    /** WAITING crab, PREPARING soup, READY salad, REJECTED tea, CANCELLED pie. */
    Reservation withKitchenStates(List<RestaurantTable> tables, int guests) {
        var r =
                confirmed(
                        tables,
                        guests,
                        List.of(
                                line(crab, 2),
                                line(soup, 1),
                                line(salad, 1),
                                line(tea, 1),
                                line(pie, 1)));
        var chef = staff(Role.KITCHEN);
        var now = Instant.now();
        var prep = item(r, soup);
        prep.setStatus(ReservationItem.Status.PREPARING);
        prep.setChef(chef);
        prep.setStartedAt(now.minusSeconds(300));
        var ready = item(r, salad);
        ready.setStatus(ReservationItem.Status.READY);
        ready.setChef(chef);
        ready.setStartedAt(now.minusSeconds(600));
        ready.setReadyAt(now.minusSeconds(120));
        item(r, tea).setStatus(ReservationItem.Status.REJECTED);
        item(r, pie).setStatus(ReservationItem.Status.CANCELLED);
        crab.setPrice(new BigDecimal("999000"));
        return r;
    }

    @Test
    void checkInOpensRoundOneWithEachDishInItsKitchenState() {
        var r = withKitchenStates(List.of(first), 2);

        checkIn(r, 2);

        var orders = ordersOf(r);
        assertThat(orders).hasSize(1);
        var order = orders.getFirst();
        assertThat(order.getStatus()).isEqualTo(Order.Status.SUBMITTED);
        assertThat(order.getRoundNumber()).isEqualTo(1);
        assertThat(order.getSubmittedAt()).isNotNull();
        assertThat(order.getSession().getTable().getId()).isEqualTo(first.getId());

        var items = orderItemsOf(r);
        assertThat(items).hasSize(3);
        assertThat(items).noneMatch(i -> i.getStatus() == OrderItem.Status.DRAFT);
        var waiting = orderItem(r, crab);
        assertThat(waiting.getStatus()).isEqualTo(OrderItem.Status.SUBMITTED);
        assertThat(waiting.getPreorder().getId()).isEqualTo(item(r, crab).getId());
        assertThat(waiting.getUnitPrice()).isEqualByComparingTo("100000");
        assertThat(waiting.getQuantity()).isEqualByComparingTo("2");
        var preparing = orderItem(r, soup);
        assertThat(preparing.getStatus()).isEqualTo(OrderItem.Status.PREPARING);
        assertThat(preparing.getChef()).isNotNull();
        assertThat(preparing.getStartedAt()).isNotNull();
        var ready = orderItem(r, salad);
        assertThat(ready.getStatus()).isEqualTo(OrderItem.Status.READY);
        assertThat(ready.getReadyAt()).isNotNull();

        var bill = sessionAt(r, first).getBill();
        assertThat(bill.getSubtotal()).isEqualByComparingTo("280000");
    }

    @Test
    void aMultiTableBookingPutsThePreorderOnTheFirstTableOnly() {
        var r = withKitchenStates(List.of(first, second), 6);

        checkIn(r, 6);

        assertThat(ordersOf(r)).hasSize(1);
        assertThat(ordersOf(r).getFirst().getSession().getId())
                .isEqualTo(sessionAt(r, first).getId());
        assertThat(db.query(Order.class, "from Order o where o.session=?1", sessionAt(r, second)))
                .isEmpty();
    }

    @Test
    void aBookingWithoutPreorderCreatesNoOrder() {
        var r = confirmed(List.of());

        checkIn(r, 2);

        assertThat(ordersOf(r)).isEmpty();
    }

    @Test
    void acceptingTheTableDoesNotCreateADraftAndHandsTheOrderToTheWaiter() {
        var r = withKitchenStates(List.of(first), 2);
        checkIn(r, 2);
        var session = sessionAt(r, first);

        waiters.accept(session.getId(), waiter);
        db.flush();

        assertThat(session.getWaiter().getId()).isEqualTo(waiter.getId());
        assertThat(
                        db.query(
                                Order.class,
                                "from Order o where o.session=?1 and o.status=?2",
                                session,
                                Order.Status.DRAFT))
                .isEmpty();
        assertThat(orderItemsOf(r)).hasSize(3);
        assertThat(ordersOf(r).getFirst().getWaiter().getId()).isEqualTo(waiter.getId());
    }

    @Test
    void waitersAreToldHowManyDishesAreReadyToCarry() {
        var r = withKitchenStates(List.of(first), 2);

        checkIn(r, 2);

        var notices =
                db.query(
                        Notification.class,
                        "from Notification n where n.kind=?1 and n.recipient=?2",
                        "RESERVATION_ARRIVED",
                        waiter);
        assertThat(notices).hasSize(1);
        assertThat(notices.getFirst().getBody()).contains("1 món đặt trước sẵn sàng");
    }

    @Test
    void anyWaiterMayCarryAReadyPreorderDishBeforeSomeoneAcceptsTheTable() {
        var r = withKitchenStates(List.of(first), 2);
        checkIn(r, 2);
        var ready = orderItem(r, salad);
        var other = staff(Role.WAITER);

        waiters.serve(sessionAt(r, first).getId(), ready.getId(), other);

        assertThat(ready.getStatus()).isEqualTo(OrderItem.Status.SERVED);
        assertThat(ready.getServedBy().getId()).isEqualTo(other.getId());
    }

    @Test
    void aWaiterCannotChangeThePreorderQuantityAtTheTable() {
        var r = withKitchenStates(List.of(first), 2);
        checkIn(r, 2);
        var session = sessionAt(r, first);
        waiters.accept(session.getId(), waiter);
        var line = orderItem(r, crab);

        assertThrows(
                ApiException.class,
                () ->
                        waiters.editDraft(
                                session.getId(), line.getId(), new BigDecimal("5"), "", waiter));
        assertThat(line.getQuantity()).isEqualByComparingTo("2");
    }

    @Test
    void aDishNoteLongerThan120CharactersIsRefused() {
        var r = withKitchenStates(List.of(first), 2);
        checkIn(r, 2);
        var session = sessionAt(r, first);
        waiters.accept(session.getId(), waiter);
        // A fresh draft line: a preorder line is already sent and is not a draft of this session.
        waiters.addDraft(session.getId(), tea.getId(), waiter);
        var line =
                db.query(
                                OrderItem.class,
                                "from OrderItem i where i.order.session=?1 and i.status=?2",
                                session,
                                OrderItem.Status.DRAFT)
                        .getFirst();

        var error =
                assertThrows(
                        ApiException.class,
                        () ->
                                waiters.editDraft(
                                        session.getId(),
                                        line.getId(),
                                        line.getQuantity(),
                                        "x".repeat(121),
                                        waiter));
        assertThat(error.getMessage()).contains("120");
    }

    @Test
    void cancellingABookingCancelsOnlyTheDishesNotStartedAndTellsTheKitchen() {
        var r = withKitchenStates(List.of(first), 2);
        item(r, tea).setStatus(ReservationItem.Status.WAITING);

        cancelWithApproval(r, "Khách báo hủy");

        assertThat(item(r, crab).getStatus()).isEqualTo(ReservationItem.Status.CANCELLED);
        assertThat(item(r, tea).getStatus()).isEqualTo(ReservationItem.Status.CANCELLED);
        assertThat(item(r, soup).getStatus()).isEqualTo(ReservationItem.Status.PREPARING);
        assertThat(item(r, salad).getStatus()).isEqualTo(ReservationItem.Status.READY);
        assertThat(kitchenNotices("PREORDER_CANCELLED", r)).isEqualTo(1);
    }

    @Test
    void aFarAwayBookingIsCancelledWithoutBotheringTheKitchen() {
        var r = confirmed(List.of(line(crab, 1)));
        r.setStartsAt(Instant.now().plusSeconds(5 * 3600L));

        cancelWithApproval(r, "Khách báo hủy");

        assertThat(item(r, crab).getStatus()).isEqualTo(ReservationItem.Status.CANCELLED);
        assertThat(kitchenNotices("PREORDER_CANCELLED", r)).isZero();
    }

    @Test
    void anUnconfirmedBookingRejectedByReceptionDropsItsWaitingDishes() {
        var r = booking(2, List.of(first), List.of(line(crab, 1)));
        assertThat(r.getStatus()).isEqualTo(Reservation.Status.PENDING);

        workspace.command(
                id(reception), map("type", "reject", "id", id(r), "reason", "Hết chỗ"));

        assertThat(r.getStatus()).isEqualTo(Reservation.Status.REJECTED);
        assertThat(item(r, crab).getStatus()).isEqualTo(ReservationItem.Status.CANCELLED);
    }

    @Test
    void noShowCancelsWaitingDishesButLeavesCookedOnesAlone() {
        var r = withKitchenStates(List.of(first), 2);
        r.setStartsAt(Instant.now().minusSeconds(31 * 60L));

        reservations.expireNoShows();

        assertThat(r.getStatus()).isEqualTo(Reservation.Status.NO_SHOW);
        assertThat(item(r, crab).getStatus()).isEqualTo(ReservationItem.Status.CANCELLED);
        assertThat(item(r, soup).getStatus()).isEqualTo(ReservationItem.Status.PREPARING);
        assertThat(item(r, salad).getStatus()).isEqualTo(ReservationItem.Status.READY);
    }

    long kitchenNotices(String kind, Reservation r) {
        return db.query(
                        Notification.class,
                        "from Notification n where n.kind=?1 and n.audienceRole=?2 and n.path=?3",
                        kind,
                        Role.KITCHEN,
                        id(r))
                .size();
    }
}
