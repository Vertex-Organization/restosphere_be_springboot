package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;
import static org.junit.jupiter.api.Assertions.*;

import com.vertex.restosphere.common.enums.MenuItemStatus;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.ReservationWorkflow;
import com.vertex.restosphere.service.WorkspaceService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * T2: editing a booking recalculates the deposit; a confirmed booking keeps its preorder and owes a
 * top-up for dishes added later.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ReservationEditRulesTests {
    @Autowired WorkspaceStore db;
    @Autowired WorkspaceService workspace;
    @Autowired ReservationWorkflow reservations;
    @Autowired com.vertex.restosphere.service.PayosPayments payos;
    @MockitoSpyBean com.vertex.restosphere.service.impl.ReservationMailer mailer;

    Employee reception;
    Area area;
    RestaurantTable table;
    MenuItem crab;
    MenuItem soup;

    @BeforeEach
    void setUp() {
        reception = new Employee();
        reception.setEmail(UUID.randomUUID() + "@test.example");
        reception.setFullName("RECEPTIONIST");
        reception.setPasswordHash("unused");
        reception.setRole(Role.RECEPTIONIST);
        db.save(reception);
        area = new Area();
        area.setName("Edit " + UUID.randomUUID());
        db.save(area);
        table = new RestaurantTable();
        table.setArea(area);
        table.setCode("E-" + UUID.randomUUID().toString().substring(0, 8));
        table.setCapacity(4);
        table.setStatus(TableStatus.AVAILABLE);
        db.save(table);
        var s = db.lock();
        s.setOpeningHours(null);
        s.setBookingWindowDays(365);
        s.setDepositRatePercent(100);
        s.setGroupGuestThreshold(200);
        crab = dish("Cua", "100000");
        soup = dish("Canh", "50000");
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

    Map<String, Object> input(Instant startsAt, List<Map<String, Object>> preorder) {
        return map(
                "customer",
                map("name", "Khach", "phone", "0908000099"),
                "startsAt",
                startsAt.toString(),
                "guests",
                2,
                "areaId",
                id(area),
                "tableId",
                id(table),
                "preorder",
                preorder);
    }

    Instant inDays(int days) {
        return Instant.now().plusSeconds(days * 86400L);
    }

    Reservation book(List<Map<String, Object>> preorder) {
        var created =
                workspace
                        .command(
                                id(reception),
                                map("type", "create", "input", input(inDays(3), preorder)))
                        .get("reservationId")
                        .toString();
        return db.get(Reservation.class, created);
    }

    void edit(Reservation r, Instant startsAt, List<Map<String, Object>> preorder) {
        workspace.command(
                id(reception),
                map("type", "edit", "id", id(r), "input", input(startsAt, preorder)));
    }

    void payDeposit(Reservation r) {
        var p = new Payment();
        p.setReservation(r);
        p.setAmount(r.getDepositAmount());
        p.setMethod(Payment.Method.PAYOS);
        p.setStatus(Payment.Status.COMPLETED);
        p.setPaidAt(Instant.now());
        db.save(p);
        r.getPayments().add(p);
    }

    Reservation confirmed(List<Map<String, Object>> preorder) {
        var r = book(preorder);
        if (r.getDepositAmount() != null) payDeposit(r);
        workspace.command(id(reception), map("type", "confirm", "id", id(r)));
        assertEquals(Reservation.Status.CONFIRMED, r.getStatus());
        return r;
    }

    List<ReservationItem> items(Reservation r) {
        return db.query(
                ReservationItem.class,
                "from ReservationItem i where i.reservation=?1 order by i.createdAt, i.id",
                r);
    }

    long history(Reservation r, String action) {
        return db.query(
                        AuditLog.class,
                        "from AuditLog h where h.targetType='RESERVATION' and h.targetId=?1 and"
                                + " h.action=?2",
                        r.getId(),
                        action)
                .size();
    }

    ReservationItem itemOf(Reservation r, MenuItem menu) {
        return items(r).stream()
                .filter(i -> i.getMenuItem().getId().equals(menu.getId()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void pendingEditRecalculatesTheDepositAndItsDueTime() {
        var r = book(List.of(line(crab, 1)));
        assertEquals(new BigDecimal("100000"), r.getDepositAmount());
        r.setDepositDueAt(Instant.now().plusSeconds(60));

        edit(r, r.getStartsAt(), List.of(line(crab, 2), line(soup, 1)));

        assertEquals(new BigDecimal("250000"), r.getDepositAmount());
        assertTrue(
                r.getDepositDueAt().isAfter(Instant.now().plusSeconds(3600)),
                "due time is recomputed for the phone booking, not left at the old value");

        edit(r, r.getStartsAt(), List.of(line(soup, 1)));
        assertEquals(new BigDecimal("50000"), r.getDepositAmount());
    }

    @Test
    void removingEveryDishClearsTheDepositOfAnUnpaidPendingBooking() {
        var r = book(List.of(line(crab, 1)));
        assertNotNull(r.getDepositAmount());

        edit(r, r.getStartsAt(), List.of());

        assertNull(r.getDepositAmount());
        assertNull(r.getDepositDueAt());
        assertNull(r.livePayosPayment());
    }

    @Test
    void addingDishesToAPendingBookingWithoutDepositCreatesOne() {
        var r = book(List.of());
        assertEquals(
                Reservation.Status.CONFIRMED, r.getStatus(), "reception's own booking is confirmed");
        // Still PENDING when no table was free yet: the preorder then asks for a deposit.
        r.setStatus(Reservation.Status.PENDING);
        assertNull(r.getDepositAmount());

        edit(r, r.getStartsAt(), List.of(line(crab, 1)));

        assertEquals(new BigDecimal("100000"), r.getDepositAmount());
        assertNotNull(r.getDepositDueAt());
    }

    @Test
    void oldPayosLinkIsCancelledWhenTheAmountChangesButNotWhenItStays() {
        var r = book(List.of(line(crab, 1)));
        var link = r.livePayosPayment();
        if (link == null) {
            link = new Payment();
            link.setReservation(r);
            link.setAmount(r.getDepositAmount());
            link.setMethod(Payment.Method.PAYOS);
            link.setStatus(Payment.Status.PENDING);
            db.save(link);
            r.getPayments().add(link);
        }

        edit(r, r.getStartsAt(), List.of(line(crab, 1)));
        assertEquals(Payment.Status.PENDING, link.getStatus(), "same amount keeps the link");

        edit(r, r.getStartsAt(), List.of(line(crab, 3)));
        assertEquals(Payment.Status.CANCELLED, link.getStatus());
        assertNull(r.livePayosPayment(), "no new link is created behind reception's back");
        assertEquals(new BigDecimal("300000"), r.getDepositAmount());
    }

    @Test
    void aPaidPendingBookingKeepsItsDepositWhateverIsEdited() {
        var r = book(List.of(line(crab, 1)));
        payDeposit(r);
        var paid = r.getDepositAmount();
        var due = r.getDepositDueAt();

        edit(r, r.getStartsAt(), List.of(line(crab, 4)));

        assertEquals(paid, r.getDepositAmount());
        assertEquals(due, r.getDepositDueAt());
    }

    @Test
    void confirmedBookingRejectsRemovingOrLoweringAPreorderedDish() {
        var r = confirmed(List.of(line(crab, 2), line(soup, 1)));
        var start = r.getStartsAt();

        for (var changed :
                List.of(
                        List.of(line(crab, 1), line(soup, 1)),
                        List.of(line(crab, 2)),
                        List.of(line(crab, 3)),
                        List.<Map<String, Object>>of())) {
            var e = assertThrows(ApiException.class, () -> edit(r, start, changed));
            assertEquals(409, e.getStatus().value());
            assertTrue(e.getMessage().contains("chỉ thêm được món"), e.getMessage());
        }
        assertEquals(2, items(r).size());
        assertEquals(0, new BigDecimal("2").compareTo(itemOf(r, crab).getQuantity()));
    }

    @Test
    void confirmedBookingMayAddDishesAndOwesATopUpForThem() {
        var r = confirmed(List.of(line(crab, 1)));
        var kept = itemOf(r, crab);
        assertEquals(0, new BigDecimal("100000").compareTo(r.depositReceived()));
        var salad = dish("Goi", "30000");

        edit(r, r.getStartsAt(), List.of(line(crab, 3), line(salad, 1)));

        assertEquals(Reservation.Status.CONFIRMED, r.getStatus(), "the booking stays confirmed");
        assertEquals(3, items(r).size(), "kept line + extra crab + salad");
        assertEquals(kept.getId(), items(r).get(0).getId());
        var crabs =
                items(r).stream()
                        .filter(i -> i.getMenuItem().getId().equals(crab.getId()))
                        .map(ReservationItem::getQuantity)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, new BigDecimal("3").compareTo(crabs));
        // 100% of 3 crabs + 1 salad; the first 100 000 is already paid.
        assertEquals(0, new BigDecimal("330000").compareTo(r.getDepositAmount()));
        assertEquals(0, new BigDecimal("100000").compareTo(r.depositReceived()));
        assertEquals(0, new BigDecimal("230000").compareTo(r.depositShortfall()));
        assertNotNull(r.getDepositDueAt(), "the top-up has a due time");
        assertEquals(1, history(r, "deposit-top-up"));
    }

    @Test
    void confirmedBookingWithoutPreorderMayStartOneAndOwesItsDeposit() {
        var r = confirmed(List.of());
        edit(r, r.getStartsAt(), List.of(line(soup, 2)));
        assertEquals(1, items(r).size());
        assertEquals(Reservation.Status.CONFIRMED, r.getStatus());
        assertEquals(0, new BigDecimal("100000").compareTo(r.getDepositAmount()));
        assertEquals(0, new BigDecimal("100000").compareTo(r.depositShortfall()));
    }

    @Test
    void sameListOnAConfirmedBookingLeavesTheDepositAlone() {
        var r = confirmed(List.of(line(crab, 1)));
        edit(r, r.getStartsAt(), List.of(line(crab, 1)));
        assertEquals(0, new BigDecimal("100000").compareTo(r.getDepositAmount()));
        assertEquals(0, r.depositShortfall().signum());
        assertEquals(0, history(r, "deposit-top-up"));
    }

    @Test
    void topUpLinkAsksOnlyForTheShortfallAndPayingItSettlesTheDeposit() {
        var r = confirmed(List.of(line(crab, 1)));
        edit(r, r.getStartsAt(), List.of(line(crab, 2)));

        workspace.command(id(reception), map("type", "deposit-link", "id", id(r)));

        var link = r.livePayosPayment();
        assertNotNull(link);
        assertEquals(0, new BigDecimal("100000").compareTo(link.getAmount()));
        payos.simulatePaid(link.getPayosOrderCode());

        assertEquals(Reservation.Status.CONFIRMED, r.getStatus());
        assertEquals(0, r.depositShortfall().signum());
        assertEquals(0, new BigDecimal("200000").compareTo(r.depositReceived()));
        assertNull(r.livePayosPayment());
        assertEquals(1, history(r, "deposit-top-up-paid"));
        var done =
                assertThrows(
                        ApiException.class,
                        () ->
                                workspace.command(
                                        id(reception), map("type", "deposit-link", "id", id(r))));
        assertTrue(done.getMessage().contains("không cần thu cọc"), done.getMessage());
    }

    @Test
    void addingMoreDishesDropsTheOldTopUpLinkAndCashHandOver() {
        var r = confirmed(List.of(line(crab, 1)));
        edit(r, r.getStartsAt(), List.of(line(crab, 2)));
        workspace.command(id(reception), map("type", "deposit-link", "id", id(r)));
        var oldLink = r.livePayosPayment();
        workspace.command(id(reception), map("type", "deposit-cash", "id", id(r)));
        assertNotNull(r.getDepositCashRequestedAt());
        assertEquals(Payment.Status.CANCELLED, oldLink.getStatus());

        edit(r, r.getStartsAt(), List.of(line(crab, 2), line(soup, 1)));

        assertNull(r.getDepositCashRequestedAt(), "the new amount needs a new hand-over");
        assertEquals(0, new BigDecimal("150000").compareTo(r.depositShortfall()));
    }

    @Test
    void anUnpaidTopUpPastItsDueTimeKeepsTheDishesAndWarnsReceptionOnce() {
        var r = confirmed(List.of(line(crab, 1)));
        edit(r, r.getStartsAt(), List.of(line(crab, 1), line(soup, 1)));
        r.setDepositDueAt(Instant.now().minusSeconds(60));
        db.flush();

        reservations.expireNoShows();
        reservations.expireNoShows();

        assertEquals(Reservation.Status.CONFIRMED, r.getStatus());
        assertEquals(2, items(r).size(), "the added dish is kept and goes on the bill");
        assertEquals(0, new BigDecimal("50000").compareTo(r.depositShortfall()));
        assertEquals(1, history(r, "deposit-top-up-overdue"));
    }

    @Test
    void addingDishesStopsTwoHoursBeforeArrivalOrLongerWhenTheKitchenNeedsIt() {
        var r = confirmed(List.of(line(crab, 1)));
        r.setStartsAt(Instant.now().plusSeconds(100 * 60));
        var e =
                assertThrows(
                        ApiException.class,
                        () -> edit(r, r.getStartsAt(), List.of(line(crab, 1), line(soup, 1))));
        assertTrue(e.getMessage().contains("Chỉ thêm món đặt trước được đến"), e.getMessage());
        assertEquals(1, items(r).size());
        assertEquals(
                120,
                com.vertex.restosphere.service.impl.ReservationWorkflowImpl
                        .preorderAddCutoffMinutes(30));
        assertEquals(
                210,
                com.vertex.restosphere.service.impl.ReservationWorkflowImpl
                        .preorderAddCutoffMinutes(180));
    }

    @Test
    void confirmedBookingAcceptsTheSameListAndKeepsKitchenStateAndOrderPrice() {
        var r = confirmed(List.of(line(crab, 2)));
        var item = itemOf(r, crab);
        var chef = new Employee();
        chef.setEmail(UUID.randomUUID() + "@test.example");
        chef.setFullName("KITCHEN");
        chef.setPasswordHash("unused");
        chef.setRole(Role.KITCHEN);
        db.save(chef);
        var started = Instant.now().minusSeconds(600);
        item.setStatus(ReservationItem.Status.PREPARING);
        item.setChef(chef);
        item.setStartedAt(started);
        db.flush();
        crab.setPrice(new BigDecimal("999000"));
        var oldDeposit = r.getDepositAmount();

        edit(r, r.getStartsAt(), List.of(line(crab, 2)));

        var after = itemOf(r, crab);
        assertEquals(item.getId(), after.getId(), "the row is kept, not recreated");
        assertEquals(ReservationItem.Status.PREPARING, after.getStatus());
        assertEquals(chef.getId(), after.getChef().getId());
        assertEquals(started, after.getStartedAt());
        assertEquals(0, new BigDecimal("100000").compareTo(after.getUnitPrice()));
        assertEquals(oldDeposit, r.getDepositAmount());
    }

    @Test
    void confirmedBookingMayEditOtherFieldsEvenIfAKeptDishIsNowSoldOut() {
        var r = confirmed(List.of(line(crab, 1)));
        crab.setStatus(MenuItemStatus.SOLD_OUT);

        var input = input(r.getStartsAt(), List.of(line(crab, 1)));
        input.put("guests", 3);
        workspace.command(id(reception), map("type", "edit", "id", id(r), "input", input));

        assertEquals(3, r.getGuestCount());
        assertEquals(1, items(r).size());
    }

    @Test
    void pendingEditStillRejectsANewlyAddedSoldOutDishButNotOneThatWasAlreadyThere() {
        var r = book(List.of(line(crab, 1)));
        crab.setStatus(MenuItemStatus.SOLD_OUT);
        soup.setStatus(MenuItemStatus.SOLD_OUT);

        assertThrows(
                ApiException.class,
                () -> edit(r, r.getStartsAt(), List.of(line(crab, 1), line(soup, 1))));

        edit(r, r.getStartsAt(), List.of(line(crab, 2)));
        assertEquals(new BigDecimal("200000"), r.getDepositAmount());
    }

    @Test
    void movingAConfirmedBookingNeedsEveryDishStillWaiting() {
        var r = confirmed(List.of(line(crab, 1), line(soup, 1)));
        var later = r.getStartsAt().plusSeconds(3600);

        itemOf(r, soup).setStatus(ReservationItem.Status.PREPARING);
        db.flush();
        var e =
                assertThrows(
                        ApiException.class,
                        () -> edit(r, later, List.of(line(crab, 1), line(soup, 1))));
        assertEquals(409, e.getStatus().value());
        assertNotEquals(later, r.getStartsAt(), "time must not have changed");

        itemOf(r, soup).setStatus(ReservationItem.Status.WAITING);
        db.flush();
        edit(r, later, List.of(line(crab, 1), line(soup, 1)));
        assertEquals(later, r.getStartsAt());
    }

    @Test
    void movingAConfirmedBookingWithoutPreorderIsAlwaysAllowed() {
        var r = confirmed(List.of());
        var later = r.getStartsAt().plusSeconds(3600);

        edit(r, later, List.of());

        assertEquals(later, r.getStartsAt());
    }

    @Test
    void failedEditLeavesNoPartialChange() {
        var r = confirmed(List.of(line(crab, 1)));
        var ids = new ArrayList<>(items(r).stream().map(i -> i.getId()).toList());

        var input = input(r.getStartsAt(), List.of());
        input.put("guests", 3);
        assertThrows(
                ApiException.class,
                () ->
                        workspace.command(
                                id(reception), map("type", "edit", "id", id(r), "input", input)));

        assertEquals(ids, items(r).stream().map(i -> i.getId()).toList());
        assertEquals(0, BigDecimal.ONE.compareTo(itemOf(r, crab).getQuantity()));
    }
}
