package com.vertex.restosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.ReservationTable;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.EmployeeRepository;
import com.vertex.restosphere.repository.RefreshTokenRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/** Waiter opens a table for a walk-in guest: POST /waiter/tables/open and GET /waiter/tables. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class WaiterOpenTableApiIntegrationTests {

    private static final String PASSWORD = "correct-horse-battery";
    private static final String OPEN = "/api/v1/waiter/tables/open";
    private static final String LIST = "/api/v1/waiter/tables";

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository users;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired AuditLogRepository auditLogs;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired PasswordEncoder passwordEncoder;

    Area mine;
    Area other;
    Employee waiter;
    Employee rival;
    Employee reception;
    String waiterToken;
    String rivalToken;
    String receptionToken;
    final List<Object> created = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        cleanUsers();
        mine = persist(area("WO Khu A"));
        other = persist(area("WO Khu B"));
        waiter = saveUser("wo-waiter@restosphere.test", Role.WAITER, mine);
        rival = saveUser("wo-rival@restosphere.test", Role.WAITER, mine);
        reception = saveUser("wo-reception@restosphere.test", Role.RECEPTIONIST, null);
        waiterToken = bearer(waiter.getEmail());
        rivalToken = bearer(rival.getEmail());
        receptionToken = bearer(reception.getEmail());
        tx.executeWithoutResult(
                s ->
                        em.createQuery("update RestaurantSettings s set s.bufferMinutes = 15")
                                .executeUpdate());
    }

    @AfterEach
    void tearDown() {
        cleanUsers();
        tx.executeWithoutResult(
                s -> {
                    for (int i = created.size() - 1; i >= 0; i--) {
                        var found = em.find(created.get(i).getClass(), idOf(created.get(i)));
                        if (found != null) em.remove(found);
                    }
                });
        created.clear();
    }

    @Test
    void waiterOpensTablesUnderOneBillAndBecomesInChargeOfThem() throws Exception {
        var first = table(mine, 4);
        var second = table(mine, 2);

        var body = ok(post(waiterToken, OPEN, json(List.of(first, second), 5, "Khách Lan")));

        assertEquals(2, ((List<?>) JsonPath.read(body, "$.opened.sessions")).size());
        var sessions = sessionsOn(first, second);
        assertEquals(2, sessions.size());
        assertTrue(sessions.stream().allMatch(s -> s.getWaiter().getId().equals(waiter.getId())));
        assertEquals(1, sessions.stream().map(s -> s.getBill().getId()).distinct().count());
        assertEquals(5, sessions.stream().mapToInt(TableSession::getGuestCount).sum());
        assertTrue(sessions.stream().allMatch(s -> "Khách Lan".equals(s.getGuestName())));
        assertTrue(sessions.stream().allMatch(s -> s.getReservation() == null));
        assertEquals(TableStatus.OCCUPIED, statusOf(first));
        assertEquals(TableStatus.OCCUPIED, statusOf(second));
    }

    @Test
    void receptionIsForbiddenFromOpeningTables() throws Exception {
        var t = table(mine, 4);

        mockMvc.perform(post(receptionToken, OPEN, json(List.of(t), 2, null)))
                .andExpect(status().isForbidden());

        assertTrue(sessionsOn(t).isEmpty());
    }

    @Test
    void tableOutsideTheWaitersAreaIsRefusedWithAnAreaCode() throws Exception {
        var foreign = table(other, 4);

        var r = mockMvc.perform(post(waiterToken, OPEN, json(List.of(foreign), 2, null)));

        r.andExpect(status().isForbidden());
        assertEquals(
                "OTHER_AREA",
                JsonPath.read(r.andReturn().getResponse().getContentAsString(), "$.code"));
        assertTrue(sessionsOn(foreign).isEmpty());
    }

    @Test
    void busyOrUnavailableTableGivesConflictWithItsOwnCode() throws Exception {
        var busy = table(mine, 4);
        var cleaning = table(mine, 4);
        var off = table(mine, 4);
        setStatus(cleaning, TableStatus.CLEANING);
        setStatus(off, TableStatus.OUT_OF_SERVICE);
        ok(post(waiterToken, OPEN, json(List.of(busy), 2, null)));

        assertCode(post(rivalToken, OPEN, json(List.of(busy), 2, null)), 409, "TABLE_IN_USE");
        assertCode(post(waiterToken, OPEN, json(List.of(cleaning), 2, null)), 409, "TABLE_IN_USE");
        assertCode(
                post(waiterToken, OPEN, json(List.of(off), 2, null)), 409, "TABLE_OUT_OF_SERVICE");
    }

    @Test
    void bookedTableIsRefusedOnlyInsideSittingPlusBufferWindow() throws Exception {
        var soon = table(mine, 4);
        var evening = table(mine, 4);
        var edgeIn = table(mine, 4);
        var edgeOut = table(mine, 4);
        var checkedIn = table(mine, 4);
        booking(soon, 30, Reservation.Status.CONFIRMED);
        booking(evening, 6 * 60, Reservation.Status.CONFIRMED);
        booking(edgeIn, 120 + 15 - 1, Reservation.Status.CONFIRMED);
        booking(edgeOut, 120 + 15 + 1, Reservation.Status.CONFIRMED);
        booking(checkedIn, 20, Reservation.Status.ARRIVED);

        assertCode(post(waiterToken, OPEN, json(List.of(soon), 2, null)), 409, "TABLE_RESERVED");
        assertCode(post(waiterToken, OPEN, json(List.of(edgeIn), 2, null)), 409, "TABLE_RESERVED");
        assertCode(
                post(waiterToken, OPEN, json(List.of(checkedIn), 2, null)), 409, "TABLE_RESERVED");
        ok(post(waiterToken, OPEN, json(List.of(evening), 2, null)));
        ok(post(waiterToken, OPEN, json(List.of(edgeOut), 2, null)));
    }

    @Test
    void pendingBookingBlocksATableButCancelledOnesDoNot() throws Exception {
        var pending = table(mine, 4);
        var cancelled = table(mine, 4);
        var farPending = table(mine, 4);
        booking(pending, 30, Reservation.Status.PENDING);
        booking(cancelled, 30, Reservation.Status.CANCELLED);
        booking(farPending, 6 * 60, Reservation.Status.PENDING);

        assertCode(post(waiterToken, OPEN, json(List.of(pending), 2, null)), 409, "TABLE_RESERVED");
        ok(post(waiterToken, OPEN, json(List.of(cancelled), 2, null)));
        ok(post(waiterToken, OPEN, json(List.of(farPending), 2, null)));
    }

    @Test
    void guestCountMustFitTheChosenTablesAndNoTableMayRepeat() throws Exception {
        var a = table(mine, 2);
        var b = table(mine, 2);

        assertCode(
                post(waiterToken, OPEN, json(List.of(a, b), 5, null)),
                400,
                "INSUFFICIENT_CAPACITY");
        assertCode(post(waiterToken, OPEN, json(List.of(a, a), 2, null)), 400, "DUPLICATE_TABLE");
        mockMvc.perform(post(waiterToken, OPEN, json(List.of(a), 0, null)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(waiterToken, OPEN, "{\"tableIds\":[],\"guests\":2}"))
                .andExpect(status().isBadRequest());
        assertTrue(sessionsOn(a, b).isEmpty());
        assertEquals(TableStatus.AVAILABLE, statusOf(a));
    }

    @Test
    void twoWaitersOpeningTheSameTableAtOnceOnlyOneSucceeds() throws Exception {
        var t = table(mine, 4);
        var go = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> calls =
                    List.of(() -> race(go, waiterToken, t), () -> race(go, rivalToken, t));
            var futures = calls.stream().map(pool::submit).toList();
            go.countDown();
            var results = new ArrayList<Integer>();
            for (var f : futures) results.add(f.get());
            results.sort(Integer::compare);
            assertEquals(List.of(201, 409), results);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, sessionsOn(t).size());
    }

    @Test
    void tableListShowsBookingAndWhyATableCannotBeOpened() throws Exception {
        var free = table(mine, 4);
        var booked = table(mine, 4);
        var foreign = table(other, 4);
        var res = booking(booked, 45, Reservation.Status.CONFIRMED);

        var body =
                mockMvc.perform(get(LIST).header(HttpHeaders.AUTHORIZATION, waiterToken))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        assertEquals(Boolean.TRUE, row(body, free, "openable"));
        assertNull(row(body, free, "reservation"));
        assertEquals(Boolean.FALSE, row(body, booked, "openable"));
        assertEquals("TABLE_RESERVED", row(body, booked, "blockCode"));
        assertEquals(res.getCode(), row(body, booked, "reservation.code"));
        assertNotNull(row(body, booked, "reservation.startsAt"));
        assertTrue(((String) row(body, booked, "blockReason")).contains(res.getCode()));
        assertEquals("OTHER_AREA", row(body, foreign, "blockCode"));
    }

    @Test
    void checkInOnlyNotifiesWaitersOfTheTableArea() throws Exception {
        var t = table(mine, 4);
        var res = booking(t, 10, Reservation.Status.CONFIRMED);
        var elsewhere = saveUser("wo-elsewhere@restosphere.test", Role.WAITER, other);
        var floating = saveUser("wo-floating@restosphere.test", Role.WAITER, null);

        mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                        "/api/v1/workspaces/staff/commands")
                                .header(HttpHeaders.AUTHORIZATION, receptionToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"type\":\"check-in\",\"id\":\"%s\",\"actualGuests\":2}"
                                                .formatted(res.getId())))
                .andExpect(status().isOk());

        var recipients = notificationRecipients("RESERVATION_ARRIVED");
        assertTrue(recipients.contains(waiter.getId()));
        assertTrue(recipients.contains(rival.getId()));
        assertTrue(recipients.contains(floating.getId()));
        assertTrue(!recipients.contains(elsewhere.getId()));
        var sessions = sessionsOn(t);
        assertEquals(1, sessions.size());
        assertNull(sessions.getFirst().getWaiter());
    }

    int race(CountDownLatch go, String token, RestaurantTable t) throws Exception {
        go.await();
        return mockMvc.perform(post(token, OPEN, json(List.of(t), 2, null)))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    // ---- helpers ----

    org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder post(
            String token, String url, String body) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    String ok(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req)
            throws Exception {
        return mockMvc.perform(req)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    void assertCode(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req,
            int expectedStatus,
            String code)
            throws Exception {
        ResultActions r = mockMvc.perform(req);
        var response = r.andReturn().getResponse();
        assertEquals(expectedStatus, response.getStatus(), response.getContentAsString());
        assertEquals(code, JsonPath.read(response.getContentAsString(), "$.code"));
        assertNotNull(JsonPath.read(response.getContentAsString(), "$.detail"));
    }

    static String json(List<RestaurantTable> tables, int guests, String name) {
        String ids = String.join(",", tables.stream().map(t -> "\"" + t.getId() + "\"").toList());
        return "{\"tableIds\":[%s],\"guests\":%d%s}"
                .formatted(ids, guests, name == null ? "" : ",\"guestName\":\"" + name + "\"");
    }

    static String rowPath(RestaurantTable t) {
        return "$[?(@.id=='" + t.getId() + "')]";
    }

    Object row(String body, RestaurantTable t, String field) {
        List<Object> hit = JsonPath.read(body, rowPath(t) + "." + field);
        return hit.isEmpty() ? null : hit.getFirst();
    }

    Area area(String name) {
        var a = new Area();
        a.setName(name + " " + UUID.randomUUID());
        return a;
    }

    RestaurantTable table(Area area, int capacity) {
        var t = new RestaurantTable();
        t.setArea(area);
        t.setCode("WO-" + UUID.randomUUID().toString().substring(0, 8));
        t.setCapacity(capacity);
        return persist(t);
    }

    Reservation booking(RestaurantTable t, int startsInMinutes, Reservation.Status status) {
        var r = new Reservation();
        r.setCode("WO-" + UUID.randomUUID().toString().substring(0, 8));
        r.setCustomerName("Khách đặt");
        r.setPhone("0909555" + (int) (Math.random() * 900 + 100));
        r.setGuestCount(2);
        r.setStartsAt(Instant.now().plusSeconds(startsInMinutes * 60L));
        r.setEndsAt(r.getStartsAt().plusSeconds(7200));
        r.setStatus(status);
        r.setSource(Reservation.Source.PHONE);
        r = persist(r);
        var link = new ReservationTable();
        link.setReservation(r);
        link.setTable(t);
        persist(link);
        return r;
    }

    void setStatus(RestaurantTable t, TableStatus status) {
        tx.executeWithoutResult(s -> em.find(RestaurantTable.class, t.getId()).setStatus(status));
    }

    TableStatus statusOf(RestaurantTable t) {
        return tx.execute(s -> em.find(RestaurantTable.class, t.getId()).getStatus());
    }

    List<TableSession> sessionsOn(RestaurantTable... tables) {
        var ids = java.util.Arrays.stream(tables).map(RestaurantTable::getId).toList();
        return tx.execute(
                s -> {
                    var list =
                            em.createQuery(
                                            "from TableSession s where s.table.id in ?1",
                                            TableSession.class)
                                    .setParameter(1, ids)
                                    .getResultList();
                    list.forEach(
                            x -> {
                                x.getWaiter();
                                x.getBill().getId();
                                if (x.getWaiter() != null) x.getWaiter().getId();
                            });
                    return list;
                });
    }

    List<UUID> notificationRecipients(String kind) {
        return tx.execute(
                s ->
                        em.createQuery(
                                        "select n.recipient.id from Notification n where n.kind=?1",
                                        UUID.class)
                                .setParameter(1, kind)
                                .getResultList());
    }

    <T> T persist(T entity) {
        T saved =
                tx.execute(
                        s -> {
                            T merged = em.merge(entity);
                            em.flush();
                            return merged;
                        });
        created.add(saved);
        return saved;
    }

    static Object idOf(Object e) {
        try {
            return e.getClass().getMethod("getId").invoke(e);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // Sessions opened through the API reference users and tables, so they go first.
    void cleanUsers() {
        tx.executeWithoutResult(
                s -> {
                    var bills =
                            em.createQuery(
                                            "select x.bill.id from TableSession x where"
                                                    + " x.table.code like 'WO-%'",
                                            UUID.class)
                                    .getResultList();
                    em.createQuery("delete from TableSession x where x.table.code like 'WO-%'")
                            .executeUpdate();
                    if (!bills.isEmpty())
                        em.createQuery("delete from Bill b where b.id in ?1")
                                .setParameter(1, bills)
                                .executeUpdate();
                    em.createQuery("delete from NotificationRead").executeUpdate();
                    em.createQuery("delete from Notification").executeUpdate();
                });
        auditLogs.deleteAll();
        refreshTokens.deleteAll();
        users.deleteAll();
    }

    Employee saveUser(String email, Role role, Area area) {
        var u = new Employee();
        u.setEmail(email);
        u.setPasswordHash(passwordEncoder.encode(PASSWORD));
        u.setFullName(role.name() + " " + email);
        u.setRole(role);
        u.setAssignedArea(area);
        return users.save(u);
    }

    String bearer(String email) throws Exception {
        String body =
                mockMvc.perform(
                                org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                        .post("/api/v1/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\"%s\",\"password\":\"%s\"}"
                                                        .formatted(email, PASSWORD)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return "Bearer " + JsonPath.read(body, "$.accessToken");
    }
}
