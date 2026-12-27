package com.vertex.restosphere;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.MenuCategory;
import com.vertex.restosphere.entity.MenuItem;
import com.vertex.restosphere.entity.Order;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.WorkspaceService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class GroupTableActionsIntegrationTests {
    @Autowired WorkspaceStore db;
    @Autowired WorkspaceService workspace;
    @Autowired BillingWorkflow billing;
    @Autowired PlatformTransactionManager transactions;

    private final List<UUID> tableIds = new ArrayList<>();
    private final List<String> sessionIds = new ArrayList<>();
    private Employee waiter;

    private <T> T inTransaction(java.util.function.Supplier<T> work) {
        return new TransactionTemplate(transactions).execute(status -> work.get());
    }

    private void paidTables(int count) {
        inTransaction(
                () -> {
                    var user = new Employee();
                    user.setEmail(UUID.randomUUID() + "@test.example");
                    user.setFullName("Cleaner");
                    user.setPasswordHash("unused");
                    user.setRole(Role.WAITER);
                    waiter = db.save(user);
                    var area = new Area();
                    area.setName("Cleaning " + UUID.randomUUID());
                    db.save(area);
                    for (int n = 0; n < count; n++) {
                        var table = new RestaurantTable();
                        table.setArea(area);
                        table.setCode("C-" + UUID.randomUUID().toString().substring(0, 8));
                        table.setCapacity(4);
                        table.setStatus(TableStatus.CLEANING);
                        db.save(table);
                        var session = new TableSession();
                        session.setTable(table);
                        var bill = billing.open();
                        session.setBill(bill);
                        bill.getSessions().add(session);
                        session.setWaiter(waiter);
                        session.setGuestCount(2);
                        session.setStartedAt(Instant.now().minusSeconds(3600));
                        session.setAcceptedAt(Instant.now().minusSeconds(3500));
                        session.setStatus(TableSession.Status.CLOSED);
                        session.setEndedAt(Instant.now().minusSeconds(60));
                        db.save(session);
                        tableIds.add(table.getId());
                        sessionIds.add(id(session));
                    }
                    return null;
                });
    }

    private void cleanTables(List<String> ids) {
        send("clean-tables", "sessionIds", ids);
    }

    private void send(String type, String key, List<String> ids) {
        workspace.command(id(waiter), map("type", type, key, ids, "confirmed", true));
    }

    private void openTables(int count) {
        paidTables(count);
        inTransaction(
                () -> {
                    sessionIds.forEach(
                            sessionId -> {
                                var session = db.get(TableSession.class, sessionId);
                                session.setStatus(TableSession.Status.OPEN);
                                session.setEndedAt(null);
                                session.setWaiter(null);
                                session.setAcceptedAt(null);
                                session.getTable().setStatus(TableStatus.OCCUPIED);
                            });
                    return null;
                });
    }

    private List<Boolean> accepted() {
        return inTransaction(
                () ->
                        sessionIds.stream()
                                .map(
                                        sessionId ->
                                                db.get(TableSession.class, sessionId)
                                                                .getAcceptedAt()
                                                        != null)
                                .toList());
    }

    private List<String> dishes(OrderItem.Status... states) {
        return inTransaction(
                () -> {
                    var category = new MenuCategory();
                    category.setName("Group " + UUID.randomUUID());
                    db.save(category);
                    var menu = new MenuItem();
                    menu.setName("Group dish");
                    menu.setCategory(category);
                    menu.setPrice(new BigDecimal("10000"));
                    db.save(menu);
                    var ids = new ArrayList<String>();
                    for (int n = 0; n < states.length; n++) {
                        var order = new Order();
                        order.setSession(db.get(TableSession.class, sessionIds.get(n)));
                        order.setWaiter(waiter);
                        order.setStatus(Order.Status.SUBMITTED);
                        order.setRoundNumber(1);
                        order.setSubmittedAt(Instant.now());
                        db.save(order);
                        var item = new OrderItem();
                        item.setOrder(order);
                        item.setMenuItem(menu);
                        item.setItemName(menu.getName());
                        item.setUnit(menu.getPriceUnit().getValue());
                        item.setUnitPrice(menu.getPrice());
                        item.setQuantity(BigDecimal.ONE);
                        item.setStatus(states[n]);
                        db.save(item);
                        ids.add(id(item));
                    }
                    return ids;
                });
    }

    private List<OrderItem.Status> dishStates(List<String> ids) {
        return inTransaction(
                () ->
                        ids.stream()
                                .map(item -> db.get(OrderItem.class, item).getStatus())
                                .toList());
    }

    private void shareOneBill() {
        inTransaction(
                () -> {
                    var first = db.get(TableSession.class, sessionIds.getFirst());
                    sessionIds.stream()
                            .skip(1)
                            .map(sessionId -> db.get(TableSession.class, sessionId))
                            .forEach(
                                    session -> {
                                        session.getBill().getSessions().remove(session);
                                        session.setBill(first.getBill());
                                        first.getBill().getSessions().add(session);
                                    });
                    return null;
                });
    }

    private Employee otherWaiter() {
        return inTransaction(
                () -> {
                    var user = new Employee();
                    user.setEmail(UUID.randomUUID() + "@test.example");
                    user.setFullName("Other");
                    user.setPasswordHash("unused");
                    user.setRole(Role.WAITER);
                    return db.save(user);
                });
    }

    private List<String> owners() {
        return inTransaction(
                () ->
                        sessionIds.stream()
                                .map(
                                        sessionId -> {
                                            var owner =
                                                    db.get(TableSession.class, sessionId)
                                                            .getWaiter();
                                            return owner == null ? "" : id(owner);
                                        })
                                .toList());
    }

    private List<Instant> acceptedAt() {
        return inTransaction(
                () ->
                        sessionIds.stream()
                                .map(sessionId -> db.get(TableSession.class, sessionId).getAcceptedAt())
                                .toList());
    }

    @Test
    void acceptingOneTableOfABillTakesTheWholeGroupWithOneTimestamp() {
        openTables(3);
        shareOneBill();

        workspace.command(id(waiter), map("type", "accept", "sessionId", sessionIds.get(1)));

        assertEquals(List.of(true, true, true), accepted());
        assertEquals(List.of(id(waiter), id(waiter), id(waiter)), owners());
        assertEquals(1, acceptedAt().stream().distinct().count());
    }

    @Test
    void anotherWaiterCannotTakeASingleTableOfAnAcceptedGroup() {
        openTables(3);
        shareOneBill();
        workspace.command(id(waiter), map("type", "accept", "sessionId", sessionIds.getFirst()));
        var other = otherWaiter();

        assertThrows(
                ApiException.class,
                () ->
                        workspace.command(
                                id(other), map("type", "accept", "sessionId", sessionIds.get(2))));
        assertEquals(List.of(id(waiter), id(waiter), id(waiter)), owners());
    }

    private Employee waiterOfAreaOf(String sessionId) {
        return inTransaction(
                () -> {
                    var user = new Employee();
                    user.setEmail(UUID.randomUUID() + "@test.example");
                    user.setFullName("Area");
                    user.setPasswordHash("unused");
                    user.setRole(Role.WAITER);
                    user.setAssignedArea(db.get(TableSession.class, sessionId).getTable().getArea());
                    return db.save(user);
                });
    }

    @Test
    void theAreaIsCheckedOnTheFirstTableOfTheBookingOnly() {
        openTables(3);
        shareOneBill();
        var elsewhere = otherWaiter();
        inTransaction(
                () -> {
                    var area = new Area();
                    area.setName("Elsewhere " + UUID.randomUUID());
                    db.save(area);
                    db.get(Employee.class, id(elsewhere)).setAssignedArea(area);
                    return null;
                });

        assertThrows(
                ApiException.class,
                () ->
                        workspace.command(
                                id(elsewhere),
                                map("type", "accept", "sessionId", sessionIds.get(1))));
        assertEquals(List.of(false, false, false), accepted());
        assertEquals(List.of("", "", ""), owners());

        var local = waiterOfAreaOf(sessionIds.getFirst());
        workspace.command(id(local), map("type", "accept", "sessionId", sessionIds.get(1)));
        assertEquals(List.of(true, true, true), accepted());
        assertEquals(List.of(id(local), id(local), id(local)), owners());
    }
    @Test
    void acceptsEveryTableAtOnce() {
        openTables(3);
        send("accept-tables", "sessionIds", sessionIds);
        assertEquals(List.of(true, true, true), accepted());
    }

    @Test
    void acceptTablesStillWorksForAMergedGroupListedTableByTable() {
        openTables(3);
        shareOneBill();

        send("accept-tables", "sessionIds", sessionIds);

        assertEquals(List.of(true, true, true), accepted());
        assertEquals(1, acceptedAt().stream().distinct().count());
    }

    @Test
    void oneTakenTableLeavesTheOthersUnaccepted() {
        openTables(3);
        send("accept-tables", "sessionIds", sessionIds.subList(2, 3));
        assertThrows(
                ApiException.class, () -> send("accept-tables", "sessionIds", sessionIds));
        assertEquals(List.of(false, false, true), accepted());
    }

    @Test
    void servesDishesOfSeveralTablesAtOnceOrNoneOfThem() {
        openTables(3);
        send("accept-tables", "sessionIds", sessionIds);
        var ids =
                dishes(
                        OrderItem.Status.READY,
                        OrderItem.Status.READY,
                        OrderItem.Status.PREPARING);
        assertThrows(ApiException.class, () -> send("serve-items", "itemIds", ids));
        assertEquals(
                List.of(
                        OrderItem.Status.READY,
                        OrderItem.Status.READY,
                        OrderItem.Status.PREPARING),
                dishStates(ids));
        send("serve-items", "itemIds", ids.subList(0, 2));
        assertEquals(
                List.of(
                        OrderItem.Status.SERVED,
                        OrderItem.Status.SERVED,
                        OrderItem.Status.PREPARING),
                dishStates(ids));
    }

    private List<Boolean> departed() {
        return inTransaction(
                () ->
                        sessionIds.stream()
                                .map(
                                        sessionId ->
                                                db.get(TableSession.class, sessionId)
                                                                .getGuestLeftAt()
                                                        != null)
                                .toList());
    }

    private List<TableStatus> statuses() {
        return inTransaction(
                () ->
                        tableIds.stream()
                                .map(
                                        table ->
                                                db.get(RestaurantTable.class, table.toString())
                                                        .getStatus())
                                .toList());
    }

    @AfterEach
    void release() {
        inTransaction(
                () -> {
                    tableIds.forEach(
                            table ->
                                    db.get(RestaurantTable.class, table.toString())
                                            .setStatus(TableStatus.AVAILABLE));
                    return null;
                });
    }

    @Test
    void cleansOnlyTheChosenTables() {
        paidTables(3);
        cleanTables(sessionIds.subList(0, 2));
        assertEquals(
                List.of(TableStatus.AVAILABLE, TableStatus.AVAILABLE, TableStatus.CLEANING),
                statuses());
        assertEquals(List.of(true, true, false), departed());
    }

    @Test
    void oneRejectedTableLeavesEveryTableUnchanged() {
        paidTables(3);
        cleanTables(sessionIds.subList(2, 3));
        assertThrows(ApiException.class, () -> cleanTables(sessionIds));
        assertEquals(
                List.of(TableStatus.CLEANING, TableStatus.CLEANING, TableStatus.AVAILABLE),
                statuses());
    }

    @Test
    void rejectsAnEmptyList() {
        paidTables(1);
        assertThrows(ApiException.class, () -> cleanTables(List.of()));
        assertEquals(List.of(TableStatus.CLEANING), statuses());
    }
}
