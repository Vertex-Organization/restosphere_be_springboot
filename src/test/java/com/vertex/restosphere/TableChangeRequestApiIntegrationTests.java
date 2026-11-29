package com.vertex.restosphere;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItems;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.repository.NotificationRepository;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
@Transactional
class TableChangeRequestApiIntegrationTests {
    private static final String BASE = "/api/v1/table-change-requests";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired WorkspaceStore db;
    @Autowired BillingWorkflow billing;
    @Autowired NotificationRepository notifications;

    private Area area;

    private Employee user(Role role) {
        var user = new Employee();
        user.setEmail(UUID.randomUUID() + "@test.example");
        user.setFullName(role.name());
        user.setPasswordHash("unused");
        user.setRole(role);
        return db.save(user);
    }

    private RestaurantTable table() {
        if (area == null) {
            area = new Area();
            area.setName("Table changes " + UUID.randomUUID());
            db.save(area);
        }
        var table = new RestaurantTable();
        table.setArea(area);
        table.setCode("TC-" + UUID.randomUUID().toString().substring(0, 8));
        table.setCapacity(4);
        table.setStatus(TableStatus.AVAILABLE);
        return db.save(table);
    }

    private TableSession session(Employee waiter) {
        var bill = billing.open();
        var session = new TableSession();
        session.setBill(bill);
        bill.getSessions().add(session);
        session.setTable(table());
        session.setWaiter(waiter);
        session.setGuestCount(2);
        session.setStartedAt(Instant.now());
        session.getTable().setStatus(TableStatus.OCCUPIED);
        return db.save(session);
    }

    private OrderItem dish(TableSession session) {
        var category = new MenuCategory();
        category.setName("Category " + UUID.randomUUID());
        db.save(category);
        var menu = new MenuItem();
        menu.setName("Dish");
        menu.setCategory(category);
        menu.setPrice(new BigDecimal("40000"));
        db.save(menu);
        var order = new Order();
        order.setSession(session);
        order.setWaiter(session.getWaiter());
        order.setStatus(Order.Status.SUBMITTED);
        order.setRoundNumber(1);
        order.setSubmittedAt(Instant.now());
        db.save(order);
        var item = new OrderItem();
        item.setOrder(order);
        item.setMenuItem(menu);
        item.setItemName("Dish");
        item.setUnit("portion");
        item.setQuantity(new BigDecimal("2"));
        item.setUnitPrice(menu.getPrice());
        item.setStatus(OrderItem.Status.SERVED);
        db.save(item);
        billing.recalculate(session.getBill());
        return item;
    }

    private RequestPostProcessor token(Employee user) {
        return jwt().jwt(j -> j.subject(user.getId().toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_" + user.getRole()));
    }

    private ResultActions send(Employee actor, String path, Object body) throws Exception {
        db.flush();
        return mvc.perform(
                post(path)
                        .with(token(actor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(body)));
    }

    private Map<String, Object> merge(TableSession target, TableSession source) {
        return Map.of(
                "type",
                "MERGE",
                "sessionId",
                target.getId(),
                "sourceSessionId",
                source.getId(),
                "reason",
                "Gộp bàn cho cùng nhóm khách");
    }

    private Map<String, Object> split(TableSession source, RestaurantTable target, OrderItem item) {
        return Map.of(
                "type", "SPLIT",
                "sessionId", source.getId(),
                "targetTableId", target.getId(),
                "guestCount", 1,
                "items", List.of(Map.of("itemId", item.getId(), "quantity", 1)));
    }

    private Map<String, Object> directSplit(RestaurantTable target, OrderItem item) {
        return Map.of(
                "targetTableId", target.getId(),
                "guestCount", 1,
                "items", List.of(Map.of("itemId", item.getId(), "quantity", 1)));
    }

    private UUID created(Employee waiter, Map<String, Object> body) throws Exception {
        var response =
                send(waiter, BASE, body)
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.status").value("PENDING"))
                        .andExpect(jsonPath("$.requestedBy.id").value(waiter.getId().toString()))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return UUID.fromString(JsonPath.read(response, "$.id"));
    }

    private ApprovalRequest request(UUID id) {
        return db.get(ApprovalRequest.class, id.toString());
    }

    private String direct(TableSession session, String action) {
        return "/api/v1/table-sessions/" + session.getId() + "/" + action;
    }

    private void assertWithdrawn(UUID id) {
        assertEquals(ApprovalRequest.Status.WITHDRAWN, request(id).getStatus());
        assertNotNull(request(id).getDecidedAt());
    }

    @Test
    void createsMergeAndSplitWithTheirPayloadsWithoutChangingSessions() throws Exception {
        var waiter = user(Role.WAITER);
        var target = session(waiter);
        var source = session(waiter);
        send(waiter, BASE, merge(target, source))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("MERGE"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.sessionId").value(target.getId().toString()))
                .andExpect(jsonPath("$.sourceSessionId").value(source.getId().toString()))
                .andExpect(jsonPath("$.tableName").value(target.getTable().getCode()))
                .andExpect(jsonPath("$.sourceTableName").value(source.getTable().getCode()))
                .andExpect(jsonPath("$.requestedBy.id").value(waiter.getId().toString()))
                .andExpect(jsonPath("$.items").isEmpty());
        assertNotEquals(target.getBill().getId(), source.getBill().getId());
        var from = session(waiter);
        var item = dish(from);
        var free = table();
        send(waiter, BASE, split(from, free, item))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("SPLIT"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.sessionId").value(from.getId().toString()))
                .andExpect(jsonPath("$.targetTableId").value(free.getId().toString()))
                .andExpect(jsonPath("$.targetTableName").value(free.getCode()))
                .andExpect(jsonPath("$.guestCount").value(1))
                .andExpect(jsonPath("$.items[0].itemId").value(item.getId().toString()))
                .andExpect(jsonPath("$.items[0].name").value("Dish"))
                .andExpect(jsonPath("$.items[0].quantity").value(1));
        assertEquals(TableStatus.AVAILABLE, free.getStatus());
        assertEquals(2, from.getGuestCount());
        assertEquals(0, new BigDecimal("2").compareTo(item.getQuantity()));
    }

    @Test
    void waitersListOnlyTheirOwnRequestsWhileManagerAndCashierListBoth() throws Exception {
        var first = user(Role.WAITER);
        var second = user(Role.WAITER);
        var firstId = created(first, merge(session(first), session(first)));
        var secondId = created(second, merge(session(second), session(second)));
        for (var waiter : List.of(first, second)) {
            var ownId = waiter == first ? firstId : secondId;
            mvc.perform(get(BASE).with(token(waiter)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[*].id", containsInAnyOrder(ownId.toString())));
            mvc.perform(get(BASE).param("status", "APPROVED").with(token(waiter)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").isEmpty());
        }
        for (var role : List.of(Role.MANAGER, Role.CASHIER)) {
            mvc.perform(get(BASE).param("status", "PENDING").with(token(user(role))))
                    .andExpect(status().isOk())
                    .andExpect(
                            jsonPath("$[*].id", hasItems(firstId.toString(), secondId.toString())));
        }
    }

    @Test
    void apiRejectsUnauthenticatedAndUnauthorizedRoles() throws Exception {
        var waiter = user(Role.WAITER);
        var target = session(waiter);
        var source = session(waiter);
        var item = dish(source);
        var free = table();
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(
                        post(BASE)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(merge(target, source))))
                .andExpect(status().isUnauthorized());
        for (var role : List.of(Role.WAITER, Role.RECEPTIONIST, Role.ADMIN, Role.KITCHEN)) {
            var actor = role == Role.WAITER ? waiter : user(role);
            send(actor, direct(target, "merge"), Map.of("sourceSessionId", source.getId()))
                    .andExpect(status().isForbidden());
            send(actor, direct(source, "split"), directSplit(free, item))
                    .andExpect(status().isForbidden());
        }
        for (var role :
                List.of(Role.MANAGER, Role.CASHIER, Role.RECEPTIONIST, Role.ADMIN, Role.KITCHEN)) {
            var actor = user(role);
            send(actor, BASE, merge(target, source)).andExpect(status().isForbidden());
            send(actor, BASE, split(source, free, item)).andExpect(status().isForbidden());
        }
        var id = created(waiter, merge(target, source));
        for (var role : List.of(Role.WAITER, Role.RECEPTIONIST, Role.ADMIN, Role.KITCHEN)) {
            send(user(role), BASE + "/" + id + "/decision", Map.of("approve", true))
                    .andExpect(status().isForbidden());
        }
        assertEquals(ApprovalRequest.Status.PENDING, request(id).getStatus());
    }

    @Test
    void rejectsDuplicatePendingRequestsInvolvingEitherMergeSession() throws Exception {
        var waiter = user(Role.WAITER);
        var target = session(waiter);
        var source = session(waiter);
        var unrelated = session(waiter);
        var item = dish(source);
        var id = created(waiter, merge(target, source));
        send(waiter, BASE, merge(target, unrelated)).andExpect(status().isConflict());
        send(waiter, BASE, merge(unrelated, source)).andExpect(status().isConflict());
        send(waiter, BASE, merge(source, unrelated)).andExpect(status().isConflict());
        send(waiter, BASE, split(source, table(), item)).andExpect(status().isConflict());
        assertEquals(ApprovalRequest.Status.PENDING, request(id).getStatus());
    }

    @Test
    void requestValidationRequiresOwnershipIncludingOtherSessionsOnSharedBills() throws Exception {
        var waiter = user(Role.WAITER);
        var other = user(Role.WAITER);
        var mine = session(waiter);
        var foreign = session(other);
        var item = dish(foreign);
        send(waiter, BASE, merge(mine, foreign)).andExpect(status().isForbidden());
        send(waiter, BASE, merge(foreign, mine)).andExpect(status().isForbidden());
        send(waiter, BASE, split(foreign, table(), item)).andExpect(status().isForbidden());
        var shared = session(waiter);
        foreign.getBill().getSessions().remove(foreign);
        foreign.setBill(shared.getBill());
        shared.getBill().getSessions().add(foreign);
        send(waiter, BASE, merge(mine, shared)).andExpect(status().isForbidden());
        assertNotEquals(mine.getBill().getId(), shared.getBill().getId());
    }

    @Test
    void rejectionRequiresANonblankReasonAndLeavesRequestPending() throws Exception {
        var waiter = user(Role.WAITER);
        var manager = user(Role.MANAGER);
        var id = created(waiter, merge(session(waiter), session(waiter)));
        send(manager, BASE + "/" + id + "/decision", Map.of("approve", false))
                .andExpect(status().isBadRequest());
        send(manager, BASE + "/" + id + "/decision", Map.of("approve", false, "reason", "   "))
                .andExpect(status().isBadRequest());
        assertEquals(ApprovalRequest.Status.PENDING, request(id).getStatus());
        assertNull(request(id).getDecidedBy());
        assertTrue(
                notifications.findVisible(waiter.getRole(), waiter).stream()
                        .noneMatch(n -> id.toString().equals(n.getPath())));
    }

    @Test
    void decisionsApplyChangesAndNotifyOnlyTheCreator() throws Exception {
        var waiter = user(Role.WAITER);
        var other = user(Role.WAITER);
        var manager = user(Role.MANAGER);
        var cashier = user(Role.CASHIER);
        for (var action : List.of("MERGE", "SPLIT", "REJECT")) {
            var target = session(waiter);
            var source = session(waiter);
            var item = dish(target);
            var free = table();
            boolean approve = !action.equals("REJECT");
            boolean merge = action.equals("MERGE");
            var id = created(waiter, merge ? merge(target, source) : split(target, free, item));
            var actor = merge ? manager : cashier;
            send(
                            actor,
                            BASE + "/" + id + "/decision",
                            Map.of("approve", approve, "reason", "  Đã kiểm tra yêu cầu  "))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(approve ? "APPROVED" : "REJECTED"))
                    .andExpect(jsonPath("$.decidedBy.id").value(actor.getId().toString()))
                    .andExpect(jsonPath("$.decidedAt").isNotEmpty())
                    .andExpect(jsonPath("$.decisionNote").value("Đã kiểm tra yêu cầu"));
            if (merge) {
                assertEquals(target.getBill().getId(), source.getBill().getId());
            } else {
                assertEquals(
                        approve ? TableStatus.OCCUPIED : TableStatus.AVAILABLE, free.getStatus());
                assertEquals(approve ? 1 : 2, target.getGuestCount());
                assertEquals(0, BigDecimal.valueOf(approve ? 1 : 2).compareTo(item.getQuantity()));
            }
            var visible =
                    notifications.findVisible(waiter.getRole(), waiter).stream()
                            .filter(
                                    n ->
                                            "REQUEST_DECIDED".equals(n.getKind())
                                                    && id.toString().equals(n.getPath()))
                            .toList();
            assertEquals(1, visible.size());
            assertEquals(waiter.getId(), visible.getFirst().getRecipient().getId());
            assertNull(visible.getFirst().getAudienceRole());
            for (var outsider : List.of(other, manager, cashier)) {
                assertTrue(
                        notifications.findVisible(outsider.getRole(), outsider).stream()
                                .noneMatch(
                                        n ->
                                                "REQUEST_DECIDED".equals(n.getKind())
                                                        && id.toString().equals(n.getPath())));
            }
            send(actor, BASE + "/" + id + "/decision", Map.of("approve", true))
                    .andExpect(status().isConflict());
        }
    }

    @Test
    void onlyCreatorCanWithdrawAndOnlyWhilePending() throws Exception {
        var waiter = user(Role.WAITER);
        var id = created(waiter, merge(session(waiter), session(waiter)));
        send(user(Role.WAITER), BASE + "/" + id + "/withdraw", Map.of())
                .andExpect(status().isForbidden());
        send(user(Role.MANAGER), BASE + "/" + id + "/withdraw", Map.of())
                .andExpect(status().isForbidden());
        assertEquals(ApprovalRequest.Status.PENDING, request(id).getStatus());
        send(waiter, BASE + "/" + id + "/withdraw", Map.of())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WITHDRAWN"));
        assertWithdrawn(id);
        send(waiter, BASE + "/" + id + "/withdraw", Map.of()).andExpect(status().isConflict());
    }

    @Test
    void approvingAnInvalidatedSplitReturnsConflictAndKeepsItPending() throws Exception {
        var waiter = user(Role.WAITER);
        var source = session(waiter);
        var item = dish(source);
        var free = table();
        var id = created(waiter, split(source, free, item));
        item.setStatus(OrderItem.Status.CANCELLED);
        send(user(Role.MANAGER), BASE + "/" + id + "/decision", Map.of("approve", true))
                .andExpect(status().isConflict());
        assertEquals(ApprovalRequest.Status.PENDING, request(id).getStatus());
        assertNull(request(id).getDecidedBy());
        assertNull(request(id).getDecidedAt());
        assertEquals(TableStatus.AVAILABLE, free.getStatus());
        assertEquals(2, source.getGuestCount());
    }

    @Test
    void directMergeWithdrawsRequestsRelatedThroughEitherSideButNotUnrelatedOnes()
            throws Exception {
        var waiter = user(Role.WAITER);
        var target = session(waiter);
        var source = session(waiter);
        var targetItem = dish(target);
        var firstId = created(waiter, split(target, table(), targetItem));
        var secondId = created(waiter, merge(session(waiter), source));
        var unrelatedId = created(waiter, merge(session(waiter), session(waiter)));
        send(user(Role.MANAGER), direct(target, "merge"), Map.of("sourceSessionId", source.getId()))
                .andExpect(status().isOk());
        assertWithdrawn(firstId);
        assertWithdrawn(secondId);
        assertEquals(ApprovalRequest.Status.PENDING, request(unrelatedId).getStatus());
        assertEquals(target.getBill().getId(), source.getBill().getId());
    }

    @Test
    void directSplitWithdrawsRelatedPendingRequest() throws Exception {
        var waiter = user(Role.WAITER);
        var source = session(waiter);
        var item = dish(source);
        var free = table();
        var id = created(waiter, merge(session(waiter), source));
        send(user(Role.CASHIER), direct(source, "split"), directSplit(free, item))
                .andExpect(status().isOk());
        assertWithdrawn(id);
        assertEquals(TableStatus.OCCUPIED, free.getStatus());
    }

    @Test
    void settlingABillClosesItsSessionAndWithdrawsRelatedPendingRequest() throws Exception {
        var waiter = user(Role.WAITER);
        var source = session(waiter);
        dish(source);
        var id = created(waiter, merge(session(waiter), source));
        var payment = new Payment();
        payment.setBill(source.getBill());
        payment.setAmount(source.getBill().getTotal());
        payment.setMethod(Payment.Method.PAYOS);
        payment.setStatus(Payment.Status.COMPLETED);
        payment.setPaidAt(Instant.now());
        db.save(payment);
        db.flush();
        billing.settle(source.getBill());
        assertEquals(Bill.Status.PAID, source.getBill().getStatus());
        assertEquals(TableSession.Status.CLOSED, source.getStatus());
        assertEquals(TableStatus.CLEANING, source.getTable().getStatus());
        assertWithdrawn(id);
    }
}
