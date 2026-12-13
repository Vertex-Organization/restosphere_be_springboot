package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.dto.request.TableMergeRequest;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.service.TableChangeRequestService;
import com.vertex.restosphere.service.WaiterService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class TableChangeRequestApiIntegrationTests extends CashierApiTestBase {
    @Autowired TableChangeRequestService requests;
    @Autowired WaiterService waiters;
    String managerToken;

    @Override
    String prefix() {
        return "tcr";
    }

    @BeforeEach
    void managerLogin() throws Exception {
        saveUser("tcr-manager@restosphere.test", Role.MANAGER);
        managerToken = bearer("tcr-manager@restosphere.test");
    }

    @AfterEach
    void cleanNotifications() {
        tx.executeWithoutResult(
                s -> {
                    em.createQuery(
                                    "delete from Notification where kind in"
                                            + " ('TABLE_CHANGE_REQUEST','TABLE_CHANGE_DECIDED','TABLE_CHANGED',"
                                            + " 'CANCEL_ITEM_REQUEST','APPROVAL','REQUEST_DECIDED','ITEM_CANCELLED')")
                            .executeUpdate();
                    // A split made right away opens a session, bill and order the fixture never saw.
                    var keep = created.stream().map(CashierApiTestBase::idOf).toList();
                    var extra =
                            em.createQuery(
                                            "select s from TableSession s where s.waiter = :w"
                                                    + " and s.id not in :keep",
                                            TableSession.class)
                                    .setParameter("w", waiter)
                                    .setParameter("keep", keep)
                                    .getResultList();
                    for (var session : extra) {
                        em.createQuery(
                                        "delete from OrderItem i where i.order.id in"
                                                + " (select o.id from Order o where o.session = :s)")
                                .setParameter("s", session)
                                .executeUpdate();
                        em.createQuery("delete from Order o where o.session = :s")
                                .setParameter("s", session)
                                .executeUpdate();
                        Bill bill = session.getBill();
                        em.remove(session);
                        em.flush();
                        if (!keep.contains(bill.getId())) {
                            em.remove(bill);
                            em.flush();
                        }
                    }
                });
    }

    /** Waiters no longer wait for approval; only an admin's request is still stored pending. */
    private String pendingMerge(Fixture a, Fixture b) {
        Employee admin = saveUser("tcr-admin-" + UUID.randomUUID() + "@restosphere.test", Role.ADMIN);
        return requests.requestMerge(
                        admin.getId(),
                        a.session().getId(),
                        new TableMergeRequest(b.session().getId(), "khach ghep ban"))
                .id()
                .toString();
    }

    private ResultActions send(HttpMethod method, String url, String token, String json)
            throws Exception {
        var req = request(method, url);
        if (token != null) {
            req = req.header(HttpHeaders.AUTHORIZATION, token);
        }
        if (json != null) {
            req = req.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mockMvc.perform(req);
    }

    private Fixture openFixture() {
        Fixture f = billFixture();
        tx.executeWithoutResult(
                s -> {
                    TableSession session = em.find(TableSession.class, f.session().getId());
                    session.setStatus(TableSession.Status.OPEN);
                    em.find(Bill.class, f.bill().getId()).setRequestedAt(null);
                });
        return f;
    }

    private RestaurantTable freeTable() {
        Fixture spare = billFixture();
        tx.executeWithoutResult(
                s ->
                        em.find(RestaurantTable.class, spare.table().getId())
                                .setStatus(TableStatus.AVAILABLE));
        tx.executeWithoutResult(
                s -> {
                    var session = em.find(TableSession.class, spare.session().getId());
                    session.setStatus(TableSession.Status.CLOSED);
                    session.setEndedAt(session.getStartedAt());
                });
        return spare.table();
    }

    private static String sessions(Fixture f) {
        return "/api/v1/table-sessions/" + f.session().getId();
    }

    private String mergeBody(Fixture other) {
        return "{\"otherSessionId\":\"%s\",\"reason\":\"khach ghep ban\"}"
                .formatted(other.session().getId());
    }

    private String splitBody(Fixture f, RestaurantTable to, String quantity) {
        return "{\"targetTableId\":\"%s\",\"guestCount\":1,\"items\":[{\"itemId\":\"%s\",\"quantity\":%s}]}"
                .formatted(to.getId(), f.item().getId(), quantity);
    }

    private ApprovalRequest stored(String id) {
        return tx.execute(s -> em.find(ApprovalRequest.class, UUID.fromString(id)));
    }

    @Test
    void mergeRequestEndpointMergesAtOnceEvenWithDishesOnBothTables() throws Exception {
        Fixture a = openFixture();
        Fixture b = openFixture();

        String body =
                ok(
                        send(
                                HttpMethod.POST,
                                sessions(a) + "/merge-requests",
                                waiterToken,
                                mergeBody(b)));

        assertThat(this.<String>json(body, "$.type")).isEqualTo("MERGE_TABLE");
        assertThat(this.<Boolean>json(body, "$.executed")).isTrue();
        assertThat(this.<String>json(body, "$.billId")).isEqualTo(a.bill().getId().toString());
        assertThat(
                        count(
                                "select count(r) from ApprovalRequest r where r.targetType = 'TABLE_SESSION'"))
                .isZero();
        assertThat(
                        count(
                                "select count(n) from Notification n where n.kind = 'TABLE_CHANGED'"
                                        + " and n.path = :p0",
                                a.bill().getId().toString()))
                .isEqualTo(1);
    }

    @Test
    void splitRequestEndpointSplitsAtOnce() throws Exception {
        Fixture a = openFixture();
        RestaurantTable free = freeTable();

        String body =
                ok(
                        send(
                                HttpMethod.POST,
                                sessions(a) + "/split-requests",
                                waiterToken,
                                splitBody(a, free, "1")));

        assertThat(this.<String>json(body, "$.type")).isEqualTo("SPLIT_TABLE");
        assertThat(this.<Boolean>json(body, "$.executed")).isTrue();
        assertThat(this.<String>json(body, "$.billId")).isNotEqualTo(a.bill().getId().toString());
        tx.executeWithoutResult(
                s ->
                        assertThat(em.find(RestaurantTable.class, free.getId()).getStatus())
                                .isEqualTo(TableStatus.OCCUPIED));
    }

    @Test
    void requestEndpointsAreRestrictedAndValidated() throws Exception {
        Fixture a = openFixture();
        Fixture b = openFixture();
        RestaurantTable free = freeTable();
        String merge = sessions(a) + "/merge-requests";
        String split = sessions(a) + "/split-requests";

        send(HttpMethod.POST, merge, null, mergeBody(b)).andExpect(status().isUnauthorized());
        send(HttpMethod.POST, merge, cashierToken, mergeBody(b)).andExpect(status().isForbidden());
        send(HttpMethod.POST, merge, managerToken, mergeBody(b)).andExpect(status().isForbidden());
        send(HttpMethod.POST, split, cashierToken, splitBody(a, free, "1"))
                .andExpect(status().isForbidden());
        send(HttpMethod.POST, merge, waiterToken, "{}").andExpect(status().isBadRequest());
        send(
                        HttpMethod.POST,
                        split,
                        waiterToken,
                        "{\"targetTableId\":\"%s\",\"guestCount\":0,\"items\":[]}"
                                .formatted(free.getId()))
                .andExpect(status().isBadRequest());
        send(HttpMethod.POST, split, waiterToken, splitBody(a, free, "1.5"))
                .andExpect(status().isBadRequest());
        assertThat(
                        count(
                                "select count(r) from ApprovalRequest r where r.targetType = 'TABLE_SESSION'"))
                .isZero();
    }

    @Test
    void aSecondRequestForTheSameTableIs409() throws Exception {
        Fixture a = openFixture();
        Fixture b = openFixture();
        pendingMerge(a, b);

        String error =
                send(HttpMethod.POST, sessions(b) + "/merge-requests", waiterToken, mergeBody(a))
                        .andExpect(status().isConflict())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        assertThat(error).contains("Bàn đang có yêu cầu ghép/tách chờ duyệt.");
    }

    @Test
    void onlyTheSenderCanWithdrawARequest() throws Exception {
        Fixture a = openFixture();
        Fixture b = openFixture();
        String id = pendingMerge(a, b);
        String url = sessions(a) + "/change-requests/" + id + "/withdraw";

        send(HttpMethod.POST, url, cashierToken, null).andExpect(status().isForbidden());
        send(HttpMethod.POST, url, waiterToken, null).andExpect(status().isForbidden());
        assertThat(stored(id).getStatus()).isEqualTo(ApprovalRequest.Status.PENDING);
    }

    @Test
    void cashierSeesRequestsAndApprovesOrRejectsThem() throws Exception {
        Fixture a = openFixture();
        Fixture b = openFixture();
        String id =
                pendingMerge(a, b);

        List<Map<String, Object>> listed =
                json(ok(call(HttpMethod.GET, "/requests", cashierToken, null)), "$");
        assertThat(listed).extracting(m -> m.get("id")).contains(id);
        String decision = BASE + "/requests/" + id + "/decision";
        send(HttpMethod.POST, decision, waiterToken, "{\"approve\":true}")
                .andExpect(status().isForbidden());
        send(HttpMethod.POST, decision, cashierToken, "{\"approve\":false}")
                .andExpect(status().isBadRequest());
        send(HttpMethod.POST, decision, cashierToken, "{\"approve\":false,\"reason\":\"abc\"}")
                .andExpect(status().isBadRequest());
        send(
                        HttpMethod.POST,
                        decision,
                        cashierToken,
                        "{\"approve\":false,\"reason\":\"%s\"}".formatted("x".repeat(201)))
                .andExpect(status().isBadRequest());
        assertThat(stored(id).getStatus()).isEqualTo(ApprovalRequest.Status.PENDING);

        String rejected =
                ok(
                        send(
                                HttpMethod.POST,
                                decision,
                                cashierToken,
                                "{\"approve\":false,\"reason\":\"Khong du dieu kien\"}"));

        assertThat(this.<String>json(rejected, "$.status")).isEqualTo("REJECTED");
        assertThat(this.<String>json(rejected, "$.decisionNote")).isEqualTo("Khong du dieu kien");
        send(HttpMethod.POST, decision, cashierToken, "{\"approve\":true}")
                .andExpect(status().isConflict());
    }

    @Test
    void cashierApprovalMergesTheBills() throws Exception {
        Fixture a = openFixture();
        Fixture b = openFixture();
        String id =
                pendingMerge(a, b);

        String body =
                ok(
                        send(
                                HttpMethod.POST,
                                BASE + "/requests/" + id + "/decision",
                                cashierToken,
                                "{\"approve\":true}"));

        assertThat(this.<String>json(body, "$.status")).isEqualTo("APPROVED");
        tx.executeWithoutResult(
                s -> {
                    var sa = em.find(TableSession.class, a.session().getId());
                    var sb = em.find(TableSession.class, b.session().getId());
                    assertThat(sa.getBill().getId()).isEqualTo(sb.getBill().getId());
                });
    }

    @Test
    void managerSeesAndDecidesRequestsThroughTheApprovalApi() throws Exception {
        Fixture a = openFixture();
        Fixture b = openFixture();
        String id =
                pendingMerge(a, b);

        List<Map<String, Object>> listed =
                json(
                        ok(
                                send(
                                        HttpMethod.GET,
                                        "/api/v1/manager/approvals?type=MERGE_TABLE&status=PENDING",
                                        managerToken,
                                        null)),
                        "$");
        assertThat(listed).extracting(m -> m.get("id")).contains(id);
        assertThat(
                        listed.stream()
                                .filter(m -> id.equals(m.get("id")))
                                .findFirst()
                                .orElseThrow()
                                .get("payload")
                                .toString())
                .contains(b.session().getId().toString());
        String url = "/api/v1/manager/approvals/" + id + "/decision";
        send(HttpMethod.POST, url, managerToken, "{\"approve\":false,\"reason\":\"abcd\"}")
                .andExpect(status().isBadRequest());

        String body =
                ok(
                        send(
                                HttpMethod.POST,
                                url,
                                managerToken,
                                "{\"approve\":false,\"reason\":\"Chua can ghep\"}"));

        assertThat(this.<String>json(body, "$.status")).isEqualTo("REJECTED");
        assertThat(this.<String>json(body, "$.type")).isEqualTo("MERGE_TABLE");
    }

    @Test
    void sharedTableChangeApiListsWithNamesAndDecides() throws Exception {
        Fixture a = openFixture();
        Fixture b = openFixture();
        String id =
                pendingMerge(a, b);
        String url = "/api/v1/table-change-requests";

        send(HttpMethod.GET, url, null, null).andExpect(status().isUnauthorized());
        String listed = ok(send(HttpMethod.GET, url + "?status=PENDING", managerToken, null));
        assertThat(this.<List<Map<String, Object>>>json(listed, "$"))
                .anySatisfy(
                        m -> {
                            assertThat(m.get("id")).isEqualTo(id);
                            assertThat(m.get("type")).isEqualTo("MERGE");
                            assertThat(m.get("tableName")).isNotNull();
                            assertThat(m.get("sourceTableName")).isNotNull();
                        });
        send(HttpMethod.POST, url + "/" + id + "/decision", waiterToken, "{\"approve\":true}")
                .andExpect(status().isForbidden());
        send(
                        HttpMethod.POST,
                        url + "/" + id + "/decision",
                        managerToken,
                        "{\"approve\":false,\"reason\":\"Khong du dieu kien\"}")
                .andExpect(status().isNoContent());
        assertThat(stored(id).getStatus()).isEqualTo(ApprovalRequest.Status.REJECTED);
    }

    @Test
    void cashierApprovesCancellingAServedDishAndTheBillDropsIt() throws Exception {
        Fixture a = openFixture();
        tx.executeWithoutResult(
                s ->
                        waiters.requestCancel(
                                a.session().getId(),
                                a.item().getId(),
                                "Món bị lỗi",
                                em.find(Employee.class, waiter.getId())));
        String id =
                tx.execute(
                        s ->
                                em.createQuery(
                                                "select r.id from ApprovalRequest r where r.targetId = :t",
                                                UUID.class)
                                        .setParameter("t", a.item().getId())
                                        .getSingleResult()
                                        .toString());
        List<Map<String, Object>> listed =
                json(ok(call(HttpMethod.GET, "/requests", cashierToken, null)), "$");
        assertThat(listed).extracting(m -> m.get("id")).contains(id);

        String body =
                ok(
                        send(
                                HttpMethod.POST,
                                BASE + "/requests/" + id + "/decision",
                                cashierToken,
                                "{\"approve\":true}"));

        assertThat(this.<String>json(body, "$.status")).isEqualTo("APPROVED");
        tx.executeWithoutResult(
                s -> {
                    assertThat(em.find(OrderItem.class, a.item().getId()).getStatus())
                            .isEqualTo(OrderItem.Status.CANCELLED);
                    assertThat(em.find(Bill.class, a.bill().getId()).getTotal())
                            .isEqualByComparingTo("0");
                });
    }

    @Test
    void moveEndpointChangesTheTable() throws Exception {
        Fixture a = openFixture();
        RestaurantTable free = freeTable();
        String url = sessions(a) + "/move";
        String json = "{\"targetTableId\":\"%s\"}".formatted(free.getId());

        send(HttpMethod.POST, url, null, json).andExpect(status().isUnauthorized());
        send(HttpMethod.POST, url, cashierToken, json).andExpect(status().isForbidden());
        send(HttpMethod.POST, url, waiterToken, "{}").andExpect(status().isBadRequest());
        String body = ok(send(HttpMethod.POST, url, waiterToken, json));

        assertThat(this.<String>json(body, "$.sessionId"))
                .isEqualTo(a.session().getId().toString());
        assertThat(this.<String>json(body, "$.billId")).isEqualTo(a.bill().getId().toString());
        tx.executeWithoutResult(
                s -> {
                    var session = em.find(TableSession.class, a.session().getId());
                    assertThat(session.getTable().getId()).isEqualTo(free.getId());
                    assertThat(session.getTable().getStatus()).isEqualTo(TableStatus.OCCUPIED);
                    assertThat(em.find(RestaurantTable.class, a.table().getId()).getStatus())
                            .isEqualTo(TableStatus.CLEANING);
                });
        send(HttpMethod.POST, url, waiterToken, json).andExpect(status().isBadRequest());
        tx.executeWithoutResult(
                s ->
                        em.find(TableSession.class, a.session().getId())
                                .setTable(em.find(RestaurantTable.class, a.table().getId())));
    }
}
