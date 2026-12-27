package com.vertex.restosphere;

import static org.junit.jupiter.api.Assertions.*;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.dto.request.ApprovalDecisionRequest;
import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.dto.request.TableMergeRequest;
import com.vertex.restosphere.dto.request.TableSplitRequest;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.ManagerApprovalService;
import com.vertex.restosphere.service.TableChangeRequestService;
import com.vertex.restosphere.service.TableSessionService;
import com.vertex.restosphere.service.WaiterService;
import com.vertex.restosphere.service.WorkspaceSnapshots;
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
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class TableChangeRequestTests {
    @Autowired WorkspaceStore db;
    @Autowired BillingWorkflow billing;
    @Autowired TableChangeRequestService requests;
    @Autowired TableSessionService sessionsService;
    @Autowired ManagerApprovalService managerApprovals;
    @Autowired WaiterService waiterService;
    @Autowired WorkspaceSnapshots snapshots;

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

    Employee ownWaiter() {
        waiter = waiter == null ? user(Role.WAITER) : waiter;
        return waiter;
    }

    Employee admin;

    // Waiters merge/split at once now; only an admin request still waits for approval.
    Employee asker() {
        admin = admin == null ? user(Role.ADMIN) : admin;
        return admin;
    }

    RestaurantTable table(TableStatus status) {
        if (area == null) {
            area = new Area();
            area.setName("Changes " + UUID.randomUUID());
            db.save(area);
        }
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("C-" + UUID.randomUUID().toString().substring(0, 8));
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
        s.setGuestCount(3);
        s.setStartedAt(Instant.now());
        table.setStatus(TableStatus.OCCUPIED);
        return db.save(s);
    }

    // A table that already ordered, so merge/split must wait for approval. The dish is free and in
    // a late round so it changes no total and never clashes with dish().
    TableSession openSession() {
        var s = session(table(TableStatus.AVAILABLE));
        var category = new MenuCategory();
        category.setName("Cat " + UUID.randomUUID());
        db.save(category);
        var menu = new MenuItem();
        menu.setName("Free");
        menu.setCategory(category);
        menu.setPrice(BigDecimal.ZERO);
        db.save(menu);
        var o = new Order();
        o.setSession(s);
        o.setWaiter(waiter);
        o.setStatus(Order.Status.SUBMITTED);
        o.setRoundNumber(99);
        o.setSubmittedAt(Instant.now());
        db.save(o);
        var i = new OrderItem();
        i.setOrder(o);
        i.setMenuItem(menu);
        i.setItemName("Free");
        i.setUnit("portion");
        i.setQuantity(BigDecimal.ONE);
        i.setUnitPrice(BigDecimal.ZERO);
        i.setStatus(OrderItem.Status.SERVED);
        db.save(i);
        return s;
    }

    OrderItem dish(TableSession s, String price) {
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
        o.setRoundNumber(1);
        o.setSubmittedAt(Instant.now());
        db.save(o);
        var i = new OrderItem();
        i.setOrder(o);
        i.setMenuItem(menu);
        i.setItemName("Dish");
        i.setUnit("portion");
        i.setQuantity(new BigDecimal("2"));
        i.setUnitPrice(new BigDecimal(price));
        i.setStatus(OrderItem.Status.SERVED);
        db.save(i);
        billing.recalculate(s.getBill());
        return i;
    }

    List<SplitItemRequest> lines(OrderItem item, String quantity) {
        return List.of(new SplitItemRequest(item.getId(), new BigDecimal(quantity)));
    }

    TableSplitRequest split(TableSession from, RestaurantTable to, OrderItem item) {
        return new TableSplitRequest(to.getId(), 1, lines(item, "1"), "Khach tach bill");
    }

    ApprovalRequest stored(UUID id) {
        return db.get(ApprovalRequest.class, id.toString());
    }

    ApprovalDecisionRequest approve() {
        return new ApprovalDecisionRequest(true, null);
    }

    ApprovalDecisionRequest reject(String reason) {
        return new ApprovalDecisionRequest(false, reason);
    }

    long notificationsFor(Role role, UUID requestId) {
        return db.query(
                        Notification.class,
                        "from Notification n where n.kind=?1 and n.audienceRole=?2 and n.path=?3",
                        "TABLE_CHANGE_REQUEST",
                        role,
                        requestId.toString())
                .size();
    }

    int status(Runnable call) {
        return assertThrows(ApiException.class, call::run).getStatus().value();
    }

    @Test
    void mergeRequestIsStoredPendingAndNothingMovesYet() {
        var a = openSession();
        var b = openSession();
        dish(a, "100000");
        dish(b, "50000");
        var oldBill = b.getBill();

        var res =
                requests.requestMerge(
                        asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));

        var r = stored(res.id());
        assertEquals(ApprovalRequest.Type.MERGE_TABLE, r.getType());
        assertEquals(ApprovalRequest.Status.PENDING, r.getStatus());
        assertEquals("TABLE_SESSION", r.getTargetType());
        assertEquals(a.getId(), r.getTargetId());
        assertTrue(r.getPayload().contains(b.getId().toString()));
        assertEquals(asker().getId(), r.getRequestedBy().getId());
        assertEquals(b.getId(), res.otherSessionId());
        assertNotEquals(a.getBill().getId(), b.getBill().getId());
        assertEquals(Bill.Status.OPEN, oldBill.getStatus());
        assertEquals(1, notificationsFor(Role.CASHIER, r.getId()));
        assertEquals(1, notificationsFor(Role.MANAGER, r.getId()));
    }

    @Test
    void splitRequestIsStoredPendingAndNothingMovesYet() {
        var a = openSession();
        var item = dish(a, "100000");
        var free = table(TableStatus.AVAILABLE);

        var res = requests.requestSplit(asker().getId(), a.getId(), split(a, free, item));

        var r = stored(res.id());
        assertEquals(ApprovalRequest.Type.SPLIT_TABLE, r.getType());
        assertEquals(ApprovalRequest.Status.PENDING, r.getStatus());
        assertEquals("Khach tach bill", r.getReason());
        assertEquals(free.getId(), res.targetTableId());
        assertEquals(1, res.guestCount());
        assertEquals(1, res.items().size());
        assertEquals(TableStatus.AVAILABLE, free.getStatus());
        assertEquals(new BigDecimal("2"), item.getQuantity());
        assertEquals(3, a.getGuestCount());
        assertEquals(1, notificationsFor(Role.CASHIER, r.getId()));
        assertEquals(1, notificationsFor(Role.MANAGER, r.getId()));
    }

    @Test
    void onlyWaiterAndAdminCanSendRequests() {
        var a = openSession();
        var b = openSession();
        var item = dish(a, "100000");
        var free = table(TableStatus.AVAILABLE);
        for (var role : List.of(Role.RECEPTIONIST, Role.CASHIER, Role.MANAGER, Role.KITCHEN)) {
            var staff = user(role);
            assertEquals(
                    403,
                    status(
                            () ->
                                    requests.requestMerge(
                                            staff.getId(),
                                            a.getId(),
                                            new TableMergeRequest(b.getId(), null))),
                    role.name());
            assertEquals(
                    403,
                    status(
                            () ->
                                    requests.requestSplit(
                                            staff.getId(), a.getId(), split(a, free, item))),
                    role.name());
        }
        var admin = user(Role.ADMIN);
        assertDoesNotThrow(
                () ->
                        requests.requestMerge(
                                admin.getId(), a.getId(), new TableMergeRequest(b.getId(), null)));
    }

    @Test
    void aWaiterOnlyRequestsForSessionsTheyServe() {
        var mine = openSession();
        var foreign = openSession();
        foreign.setWaiter(user(Role.WAITER));
        var item = dish(mine, "100000");
        var free = table(TableStatus.AVAILABLE);
        var other = foreign.getWaiter();

        assertEquals(
                403,
                status(
                        () ->
                                requests.requestMerge(
                                        waiter.getId(),
                                        mine.getId(),
                                        new TableMergeRequest(foreign.getId(), null))));
        assertEquals(
                403,
                status(
                        () ->
                                requests.requestSplit(
                                        other.getId(), mine.getId(), split(mine, free, item))));
    }

    @Test
    void conditionsAreCheckedWhenSending() {
        var a = openSession();
        var b = openSession();
        var item = dish(a, "100000");
        var busy = table(TableStatus.OCCUPIED);

        assertEquals(
                400,
                status(
                        () ->
                                requests.requestMerge(
                                        asker().getId(),
                                        a.getId(),
                                        new TableMergeRequest(a.getId(), null))));
        assertEquals(
                409,
                status(
                        () ->
                                requests.requestSplit(
                                        asker().getId(), a.getId(), split(a, busy, item))));
        assertEquals(
                400,
                status(
                        () ->
                                requests.requestSplit(
                                        asker().getId(),
                                        a.getId(),
                                        new TableSplitRequest(
                                                table(TableStatus.AVAILABLE).getId(),
                                                3,
                                                lines(item, "1"),
                                                null))));
        assertEquals(
                400,
                status(
                        () ->
                                requests.requestSplit(
                                        asker().getId(),
                                        a.getId(),
                                        new TableSplitRequest(
                                                table(TableStatus.AVAILABLE).getId(),
                                                1,
                                                lines(item, "5"),
                                                null))));
        b.getBill().setDiscountValue(new BigDecimal("1000"));
        assertEquals(
                409,
                status(
                        () ->
                                requests.requestMerge(
                                        asker().getId(),
                                        a.getId(),
                                        new TableMergeRequest(b.getId(), null))));
        assertEquals(
                0,
                db.query(
                                ApprovalRequest.class,
                                "from ApprovalRequest r where r.targetType='TABLE_SESSION'")
                        .size());
    }

    @Test
    void aTableHasOnlyOnePendingRequestIncludingTheOtherTableOfAMerge() {
        var a = openSession();
        var b = openSession();
        var c = openSession();
        var item = dish(a, "100000");
        var free = table(TableStatus.AVAILABLE);
        requests.requestMerge(asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));

        var merge =
                assertThrows(
                        ApiException.class,
                        () ->
                                requests.requestMerge(
                                        asker().getId(),
                                        a.getId(),
                                        new TableMergeRequest(c.getId(), null)));
        assertEquals(HttpStatus.CONFLICT, merge.getStatus());
        assertEquals("Bàn đang có yêu cầu ghép/tách chờ duyệt.", merge.getMessage());
        assertEquals(
                409,
                status(
                        () ->
                                requests.requestMerge(
                                        asker().getId(),
                                        c.getId(),
                                        new TableMergeRequest(b.getId(), null))));
        assertEquals(
                409,
                status(
                        () ->
                                requests.requestSplit(
                                        asker().getId(),
                                        b.getId(),
                                        split(b, free, dish(b, "1000")))));
        assertEquals(
                409,
                status(
                        () ->
                                requests.requestSplit(
                                        asker().getId(), a.getId(), split(a, free, item))));
        assertDoesNotThrow(
                () ->
                        requests.requestSplit(
                                asker().getId(), c.getId(), split(c, free, dish(c, "1000"))));
    }

    @Test
    void waitingTablesCanStillOrder() {
        var a = openSession();
        var b = openSession();
        dish(a, "100000");
        var menu = dish(b, "50000").getMenuItem();
        requests.requestMerge(asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));

        assertDoesNotThrow(() -> waiterService.addDraft(a.getId(), menu.getId(), waiter));
        assertEquals(TableSession.Status.OPEN, a.getStatus());
    }

    @Test
    void withdrawingFreesTheTablesForANewRequest() {
        var a = openSession();
        var b = openSession();
        dish(a, "100000");
        var res =
                requests.requestMerge(
                        asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));

        var out = requests.withdraw(asker().getId(), a.getId(), res.id());

        assertEquals(ApprovalRequest.Status.WITHDRAWN, out.status());
        assertEquals(ApprovalRequest.Status.WITHDRAWN, stored(res.id()).getStatus());
        assertEquals(409, status(() -> requests.withdraw(asker().getId(), a.getId(), res.id())));
    }

    @Test
    void onlyTheSenderOrAdminCanWithdraw() {
        var a = openSession();
        var b = openSession();
        var res =
                requests.requestMerge(
                        asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));
        var other = user(Role.WAITER);
        var cashier = user(Role.CASHIER);

        assertEquals(403, status(() -> requests.withdraw(other.getId(), a.getId(), res.id())));
        assertEquals(403, status(() -> requests.withdraw(cashier.getId(), a.getId(), res.id())));
        assertEquals(404, status(() -> requests.withdraw(asker().getId(), b.getId(), res.id())));
        assertEquals(ApprovalRequest.Status.PENDING, stored(res.id()).getStatus());
        assertDoesNotThrow(() -> requests.withdraw(user(Role.ADMIN).getId(), a.getId(), res.id()));
    }

    @Test
    void cashierApprovesAMergeAndTheWaiterIsTold() {
        var a = openSession();
        var b = openSession();
        dish(a, "100000");
        dish(b, "50000");
        var oldBill = b.getBill();
        var res =
                requests.requestMerge(
                        asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));
        var cashier = user(Role.CASHIER);

        var out = requests.decide(cashier.getId(), res.id(), approve());

        assertEquals(ApprovalRequest.Status.APPROVED, out.status());
        assertEquals(cashier.getId(), out.decidedBy());
        assertNotNull(stored(res.id()).getDecidedAt());
        assertEquals(a.getBill().getId(), b.getBill().getId());
        assertEquals(Bill.Status.VOIDED, oldBill.getStatus());
        assertEquals(new BigDecimal("300000"), a.getBill().getTotal());
        var told =
                db.query(
                        Notification.class,
                        "from Notification n where n.kind='TABLE_CHANGE_DECIDED' and n.recipient=?1",
                        asker());
        assertEquals(1, told.size());
        assertTrue(told.get(0).getTitle().contains("đã được duyệt"));
    }

    @Test
    void payingTheBillEndsAPendingMergeOfItsTables() {
        var a = openSession();
        var b = openSession();
        var res =
                requests.requestMerge(
                        asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));

        // Both bills are 0đ, so settling pays b at once, as close-zero would.
        billing.settle(b.getBill());

        var r = stored(res.id());
        assertEquals(Bill.Status.PAID, b.getBill().getStatus());
        assertEquals(ApprovalRequest.Status.REJECTED, r.getStatus());
        assertEquals(
                com.vertex.restosphere.service.impl.PendingTableChanges.PAID_NOTE,
                r.getDecisionNote());
        assertNotNull(r.getDecidedAt());
        var told =
                db.query(
                        Notification.class,
                        "from Notification n where n.kind='TABLE_CHANGE_DECIDED' and n.recipient=?1",
                        asker());
        assertEquals(1, told.size());
        assertTrue(told.get(0).getTitle().contains("hết hiệu lực"));
    }

    @Test
    void approvingARequestWhoseTableWasAlreadyPaidEndsItInsteadOfFailing() {
        var a = openSession();
        var b = openSession();
        var res =
                requests.requestMerge(
                        asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));
        // A request left over from before payments ended them.
        b.setStatus(TableSession.Status.CLOSED);

        var out = requests.decide(user(Role.CASHIER).getId(), res.id(), approve());

        assertEquals(ApprovalRequest.Status.REJECTED, out.status());
        assertNotEquals(a.getBill().getId(), b.getBill().getId());
    }

    @Test
    void managerApprovesASplitThroughTheApprovalApi() {
        var a = openSession();
        var item = dish(a, "100000");
        var free = table(TableStatus.AVAILABLE);
        var res = requests.requestSplit(asker().getId(), a.getId(), split(a, free, item));
        var manager = user(Role.MANAGER);

        var out =
                managerApprovals.decide(
                        manager.getId(), res.id(), new ApprovalDecisionRequest(true, "Đồng ý"));

        assertEquals(ApprovalRequest.Status.APPROVED, out.status());
        assertEquals("Bàn " + a.getTable().getCode(), out.targetLabel());
        assertEquals(TableStatus.OCCUPIED, free.getStatus());
        assertEquals(new BigDecimal("1"), item.getQuantity());
        assertEquals(2, a.getGuestCount());
        var moved =
                db.query(TableSession.class, "from TableSession s where s.table=?1", free).get(0);
        assertEquals(1, moved.getGuestCount());
        assertNotEquals(a.getBill().getId(), moved.getBill().getId());
        assertEquals(new BigDecimal("100000"), moved.getBill().getSubtotal());
    }

    @Test
    void splitWithoutItemsIsRequestedAndApprovedWithAnEmptyBill() {
        var a = openSession();
        dish(a, "100000");
        var free = table(TableStatus.AVAILABLE);
        var manager = user(Role.MANAGER);

        var res =
                requests.requestSplit(
                        asker().getId(),
                        a.getId(),
                        new TableSplitRequest(free.getId(), 1, null, null));

        assertTrue(res.items().isEmpty());
        assertTrue(stored(res.id()).getPayload().contains("\"items\":[]"));
        assertEquals(TableStatus.AVAILABLE, free.getStatus());

        managerApprovals.decide(manager.getId(), res.id(), new ApprovalDecisionRequest(true, null));

        assertEquals(TableStatus.OCCUPIED, free.getStatus());
        assertEquals(2, a.getGuestCount());
        var moved =
                db.query(TableSession.class, "from TableSession s where s.table=?1", free).get(0);
        assertEquals(1, moved.getGuestCount());
        assertEquals(0, db.query(Order.class, "from Order o where o.session=?1", moved).size());
        assertEquals(0, BigDecimal.ZERO.compareTo(moved.getBill().getTotal()));
        assertNotEquals(a.getBill().getId(), moved.getBill().getId());
    }

    @Test
    void rejectingNeedsAFiveToTwoHundredCharacterReason() {
        var a = openSession();
        var b = openSession();
        var res =
                requests.requestMerge(
                        asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));
        var manager = user(Role.MANAGER);

        assertEquals(400, status(() -> requests.decide(manager.getId(), res.id(), reject(null))));
        assertEquals(
                400, status(() -> requests.decide(manager.getId(), res.id(), reject("  ab "))));
        assertEquals(
                400,
                status(() -> requests.decide(manager.getId(), res.id(), reject("x".repeat(201)))));
        assertEquals(
                400,
                status(() -> managerApprovals.decide(manager.getId(), res.id(), reject("abc"))));
        assertEquals(ApprovalRequest.Status.PENDING, stored(res.id()).getStatus());

        var out = requests.decide(manager.getId(), res.id(), reject("Khách chưa muốn ghép"));

        assertEquals(ApprovalRequest.Status.REJECTED, out.status());
        assertEquals("Khách chưa muốn ghép", out.decisionNote());
        assertNotEquals(a.getBill().getId(), b.getBill().getId());
        var told =
                db.query(
                        Notification.class,
                        "from Notification n where n.kind='TABLE_CHANGE_DECIDED' and n.recipient=?1",
                        asker());
        assertEquals("Khách chưa muốn ghép", told.get(0).getBody());
        assertDoesNotThrow(
                () ->
                        requests.requestMerge(
                                asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null)));
    }

    @Test
    void approvalChecksTheConditionsAgainAndKeepsTheRequestPending() {
        var a = openSession();
        var b = openSession();
        var item = dish(a, "100000");
        dish(b, "50000");
        var free = table(TableStatus.AVAILABLE);
        var merge =
                requests.requestMerge(
                        asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));
        var cashier = user(Role.CASHIER);
        var qr = new Payment();
        qr.setBill(b.getBill());
        qr.setAmount(new BigDecimal("50000"));
        qr.setMethod(Payment.Method.PAYOS);
        qr.setStatus(Payment.Status.PENDING);
        db.save(qr);

        var blocked =
                assertThrows(
                        ApiException.class,
                        () -> requests.decide(cashier.getId(), merge.id(), approve()));

        assertEquals(HttpStatus.CONFLICT, blocked.getStatus());
        assertTrue(blocked.getMessage().contains("mã QR payOS"));
        assertEquals(ApprovalRequest.Status.PENDING, stored(merge.id()).getStatus());
        assertNotEquals(a.getBill().getId(), b.getBill().getId());
        assertEquals(
                0,
                db.query(
                                Notification.class,
                                "from Notification n where n.kind='TABLE_CHANGE_DECIDED'")
                        .size());

        qr.setStatus(Payment.Status.CANCELLED);
        requests.withdraw(asker().getId(), a.getId(), merge.id());
        var splitReq = requests.requestSplit(asker().getId(), a.getId(), split(a, free, item));
        free.setStatus(TableStatus.OCCUPIED);
        var busy =
                assertThrows(
                        ApiException.class,
                        () -> requests.decide(cashier.getId(), splitReq.id(), approve()));
        assertEquals(HttpStatus.CONFLICT, busy.getStatus());
        assertEquals("Bàn được chọn không trống.", busy.getMessage());
        assertEquals(ApprovalRequest.Status.PENDING, stored(splitReq.id()).getStatus());

        free.setStatus(TableStatus.AVAILABLE);
        item.setQuantity(BigDecimal.ZERO.add(BigDecimal.ONE));
        assertDoesNotThrow(() -> requests.decide(cashier.getId(), splitReq.id(), approve()));
    }

    @Test
    void approvalFailsWhenTheItemQuantityIsNoLongerEnough() {
        var a = openSession();
        var item = dish(a, "100000");
        var free = table(TableStatus.AVAILABLE);
        var res =
                requests.requestSplit(
                        asker().getId(),
                        a.getId(),
                        new TableSplitRequest(free.getId(), 1, lines(item, "2"), null));
        item.setQuantity(BigDecimal.ONE);
        var cashier = user(Role.CASHIER);

        var error =
                assertThrows(
                        ApiException.class,
                        () -> requests.decide(cashier.getId(), res.id(), approve()));

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals("Số lượng tách không được vượt quá số lượng của món.", error.getMessage());
        assertEquals(ApprovalRequest.Status.PENDING, stored(res.id()).getStatus());
        assertEquals(TableStatus.AVAILABLE, free.getStatus());
    }

    @Test
    void decidedRequestsCannotBeDecidedAgainAndWaitersCannotDecide() {
        var a = openSession();
        var b = openSession();
        var res =
                requests.requestMerge(
                        asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));
        var cashier = user(Role.CASHIER);

        assertEquals(403, status(() -> requests.decide(waiter.getId(), res.id(), approve())));
        assertEquals(
                403,
                status(
                        () ->
                                requests.decide(
                                        user(Role.RECEPTIONIST).getId(), res.id(), approve())));
        requests.decide(cashier.getId(), res.id(), approve());
        assertEquals(409, status(() -> requests.decide(cashier.getId(), res.id(), approve())));
        assertEquals(
                404, status(() -> requests.decide(cashier.getId(), UUID.randomUUID(), approve())));
    }

    @Test
    void anAdminCannotApproveTheirOwnRequest() {
        var a = openSession();
        var b = openSession();
        var admin = user(Role.ADMIN);
        var res =
                requests.requestMerge(
                        admin.getId(), a.getId(), new TableMergeRequest(b.getId(), null));

        assertEquals(409, status(() -> requests.decide(admin.getId(), res.id(), approve())));
        assertDoesNotThrow(() -> requests.decide(user(Role.MANAGER).getId(), res.id(), approve()));
    }

    @Test
    void requestsAreListedForWaiterCashierAndManager() {
        var a = openSession();
        var b = openSession();
        var res =
                requests.requestMerge(
                        asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));
        var cashier = user(Role.CASHIER);
        var manager = user(Role.MANAGER);
        db.flush();

        for (var who : List.of(waiter, cashier)) {
            String workspace = who.getRole() == Role.CASHIER ? "cashier" : "staff";
            @SuppressWarnings("unchecked")
            var list =
                    (List<Map<String, Object>>) snapshots.snapshot(workspace, who).get("requests");
            var found =
                    list.stream()
                            .filter(m -> res.id().toString().equals(String.valueOf(m.get("id"))))
                            .findFirst();
            assertTrue(found.isPresent(), workspace);
            assertEquals(ApprovalRequest.Type.MERGE_TABLE, found.get().get("type"));
            assertEquals(a.getBill().getId().toString(), String.valueOf(found.get().get("billId")));
            assertTrue(found.get().get("payload").toString().contains(b.getId().toString()));
        }
        var listed =
                managerApprovals.list(
                        manager.getId(),
                        ApprovalRequest.Status.PENDING,
                        ApprovalRequest.Type.MERGE_TABLE);
        assertEquals(1, listed.size());
        assertEquals(res.id(), listed.get(0).id());
        assertEquals("Bàn " + a.getTable().getCode(), listed.get(0).targetLabel());
        assertEquals(a.getBill().getId(), listed.get(0).billId());
        assertTrue(listed.get(0).payload().contains(b.getId().toString()));
    }

    @Test
    void movingASessionKeepsTheBillAndCleansTheOldTable() {
        var a = openSession();
        dish(a, "100000");
        var oldTable = a.getTable();
        var free = table(TableStatus.AVAILABLE);
        var billId = a.getBill().getId();

        var result = sessionsService.move(waiter.getId(), a.getId(), free.getId());

        assertEquals(a.getId(), result.sessionId());
        assertEquals(billId, result.billId());
        assertEquals(free.getId(), a.getTable().getId());
        assertEquals(billId, a.getBill().getId());
        assertEquals(TableStatus.OCCUPIED, free.getStatus());
        assertEquals(TableStatus.CLEANING, oldTable.getStatus());
        assertEquals(TableSession.Status.OPEN, a.getStatus());
        assertEquals(
                1,
                db.query(
                                AuditLog.class,
                                "from AuditLog l where l.action='move-session' and l.actor=?1",
                                waiter)
                        .size());
    }

    @Test
    void movingNeedsAFreeTableAndOwnership() {
        var a = openSession();
        var b = openSession();
        var cleaning = table(TableStatus.CLEANING);
        var reserved = table(TableStatus.AVAILABLE);
        session(reserved).setStatus(TableSession.Status.OPEN);
        reserved.setStatus(TableStatus.AVAILABLE);
        var free = table(TableStatus.AVAILABLE);
        var other = user(Role.WAITER);

        assertEquals(
                409,
                status(
                        () ->
                                sessionsService.move(
                                        waiter.getId(), a.getId(), b.getTable().getId())));
        assertEquals(
                409,
                status(() -> sessionsService.move(waiter.getId(), a.getId(), cleaning.getId())));
        assertEquals(
                409,
                status(() -> sessionsService.move(waiter.getId(), a.getId(), reserved.getId())));
        assertEquals(
                400,
                status(
                        () ->
                                sessionsService.move(
                                        waiter.getId(), a.getId(), a.getTable().getId())));
        assertEquals(
                404,
                status(() -> sessionsService.move(waiter.getId(), a.getId(), UUID.randomUUID())));
        assertEquals(
                403, status(() -> sessionsService.move(other.getId(), a.getId(), free.getId())));
        for (var role : List.of(Role.CASHIER, Role.MANAGER, Role.RECEPTIONIST)) {
            var staff = user(role);
            assertEquals(
                    403,
                    status(() -> sessionsService.move(staff.getId(), a.getId(), free.getId())),
                    role.name());
        }
        assertEquals(TableStatus.AVAILABLE, free.getStatus());
        assertDoesNotThrow(
                () -> sessionsService.move(user(Role.ADMIN).getId(), a.getId(), free.getId()));
    }

    @Test
    void closedSessionsAndSessionsWithAPendingRequestCannotMove() {
        var a = openSession();
        var b = openSession();
        var free = table(TableStatus.AVAILABLE);
        requests.requestMerge(asker().getId(), a.getId(), new TableMergeRequest(b.getId(), null));

        var blocked =
                assertThrows(
                        ApiException.class,
                        () -> sessionsService.move(waiter.getId(), b.getId(), free.getId()));
        assertEquals(409, blocked.getStatus().value());
        assertEquals("Bàn đang có yêu cầu ghép/tách chờ duyệt.", blocked.getMessage());

        var c = openSession();
        c.setStatus(TableSession.Status.CLOSED);
        assertEquals(
                409, status(() -> sessionsService.move(waiter.getId(), c.getId(), free.getId())));
    }

    @Test
    void waitersMergeAndSplitDirectlyEvenWithMoneyAndTheCashierIsTold() {
        var a = openSession();
        var b = openSession();
        var item = dish(a, "100000");
        dish(b, "50000");
        var free = table(TableStatus.AVAILABLE);

        sessionsService.merge(waiter.getId(), a.getId(), b.getId());
        assertEquals(a.getBill().getId(), b.getBill().getId());
        var split =
                sessionsService.split(waiter.getId(), a.getId(), free.getId(), lines(item, "1"), 1);
        assertNotEquals(a.getBill().getId(), split.billId());
        assertEquals(
                2,
                db.query(
                                Notification.class,
                                "from Notification n where n.kind='TABLE_CHANGED' and n.audienceRole=?1",
                                Role.CASHIER)
                        .size());
    }
}
