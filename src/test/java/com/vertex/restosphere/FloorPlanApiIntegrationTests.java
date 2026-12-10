package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.repository.AreaRepository;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.EmployeeRepository;
import com.vertex.restosphere.repository.RefreshTokenRepository;
import com.vertex.restosphere.repository.RestaurantTableRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class FloorPlanApiIntegrationTests {

    private static final String PASSWORD = "correct-horse-battery";
    private static final String URL = "/api/v1/manager/floor-plan";

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository users;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired AuditLogRepository auditLogs;
    @Autowired RestaurantTableRepository tables;
    @Autowired AreaRepository areas;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired PasswordEncoder passwordEncoder;

    String token;
    Area areaA;
    Area areaB;
    final List<Object> created = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        cleanUsers();
        saveUser("fp-manager@restosphere.test", Role.MANAGER);
        token = bearer("fp-manager@restosphere.test");
        areaA = persist(area("FP Khu A"));
        areaB = persist(area("FP Khu B"));
    }

    @AfterEach
    void tearDown() {
        tx.executeWithoutResult(
                s -> {
                    for (int i = created.size() - 1; i >= 0; i--) {
                        Object entity = created.get(i);
                        if (entity instanceof Area) continue;
                        Object managed = em.find(entity.getClass(), idOf(entity));
                        if (managed != null) em.remove(managed);
                    }
                    // Tables the API created, then the areas (and any renamed by a test).
                    em.createQuery("delete from RestaurantTable t where t.area.id in :ids")
                            .setParameter("ids", List.of(areaA.getId(), areaB.getId()))
                            .executeUpdate();
                    em.createQuery("delete from Area a where a.id in :ids or a.name like 'FP %'")
                            .setParameter("ids", List.of(areaA.getId(), areaB.getId()))
                            .executeUpdate();
                });
        created.clear();
        cleanUsers();
    }

    @Test
    void oneSaveMovesResizesEditsAndCreatesTables() throws Exception {
        RestaurantTable t1 = persist(table("FP-1", areaA, TableStatus.AVAILABLE));

        save("""
                        {"areas":[{"id":"%s","name":"FP Sân vườn","x":5,"y":10,"w":30,"h":25}],
                         "tables":[%s],
                         "created":[{"areaId":"%s","code":"FP-2","seats":2,"x":20,"y":20,"w":4,"h":4,"rotation":0,"shape":"RECT"}]}
                        """
                        .formatted(
                                areaA.getId(),
                                layout(t1.getId(), areaB, "FP-1B", 6, 50.5, 60, 45, "ROUND"),
                                areaA.getId()))
                .andExpect(status().isOk());

        List<Map<String, Object>> list = managerTables();
        Map<String, Object> moved = byCode(list, "FP-1B");
        assertThat(moved.get("areaId")).isEqualTo(areaB.getId().toString());
        assertThat(moved.get("seats")).isEqualTo(6);
        assertThat(moved.get("plan"))
                .isEqualTo(
                        Map.of(
                                "x",
                                50.5,
                                "y",
                                60.0,
                                "w",
                                5.0,
                                "h",
                                4.0,
                                "rotation",
                                45,
                                "shape",
                                "ROUND"));
        assertThat(byCode(list, "FP-2").get("areaId")).isEqualTo(areaA.getId().toString());

        String areaBody =
                mockMvc.perform(get("/api/v1/areas").header(HttpHeaders.AUTHORIZATION, token))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        List<Map<String, Object>> areaList =
                JsonPath.read(areaBody, "$[?(@.id=='%s')]".formatted(areaA.getId()));
        assertThat(areaList.get(0).get("name")).isEqualTo("FP Sân vườn");
        assertThat(areaList.get(0).get("plan"))
                .isEqualTo(Map.of("x", 5.0, "y", 10.0, "w", 30.0, "h", 25.0));
        assertThat(auditLogs.findAll())
                .anySatisfy(l -> assertThat(l.getAction()).isEqualTo("FLOOR_PLAN_UPDATED"));
    }

    @Test
    void busyTablesOnlyMoveAndAFailedSaveChangesNothing() throws Exception {
        RestaurantTable served = persist(table("FP-S", areaA, TableStatus.OCCUPIED));
        RestaurantTable free = persist(table("FP-F", areaA, TableStatus.AVAILABLE));
        openSession(served);

        save(tablesOnly(layout(served.getId(), areaB, "FP-S", 4, 30, 30, 0, "RECT")))
                .andExpect(status().isOk());
        assertThat(byCode(managerTables(), "FP-S").get("areaId"))
                .isEqualTo(areaB.getId().toString());

        save(tablesOnly(
                        layout(free.getId(), areaA, "FP-F", 4, 70, 70, 0, "RECT")
                                + ","
                                + layout(served.getId(), areaB, "FP-S", 8, 30, 30, 0, "RECT")))
                .andExpect(status().isConflict())
                .andExpect(
                        jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("FP-S")));
        assertThat(byCode(managerTables(), "FP-F").get("plan")).isNull();

        save("{\"deleted\":[\"%s\"]}".formatted(served.getId())).andExpect(status().isConflict());
        assertThat(tables.existsById(served.getId())).isTrue();
    }

    @Test
    void codesMaySwapButNotRepeat() throws Exception {
        RestaurantTable a = persist(table("FP-A", areaA, TableStatus.AVAILABLE));
        RestaurantTable b = persist(table("FP-B", areaA, TableStatus.AVAILABLE));

        save(tablesOnly(
                        layout(a.getId(), areaA, "FP-B", 4, 10, 10, 0, "RECT")
                                + ","
                                + layout(b.getId(), areaA, "FP-A", 4, 20, 20, 0, "RECT")))
                .andExpect(status().isOk());
        assertThat(tables.findById(a.getId()).orElseThrow().getCode()).isEqualTo("FP-B");

        save("""
                        {"created":[{"areaId":"%s","code":"FP-A","seats":2,"x":20,"y":20,"w":4,"h":4,"rotation":0,"shape":"RECT"}]}
                        """
                        .formatted(areaA.getId()))
                .andExpect(status().isConflict());
    }

    @Test
    void placementMustStayOnThePlan() throws Exception {
        RestaurantTable t = persist(table("FP-G", areaA, TableStatus.AVAILABLE));
        for (String bad :
                List.of(
                        layout(t.getId(), areaA, "FP-G", 4, 120, 10, 0, "RECT"),
                        layout(t.getId(), areaA, "FP-G", 4, 10, 10, 360, "RECT"),
                        layout(t.getId(), areaA, "FP-G", 4, 10, 10, 0, "STAR"),
                        layout(t.getId(), areaA, "FP-G", 21, 10, 10, 0, "RECT"))) {
            save(tablesOnly(bad)).andExpect(status().isBadRequest());
        }
        save("""
                        {"areas":[{"id":"%s","name":"FP Khu A","x":80,"y":10,"w":30,"h":10}]}
                        """
                        .formatted(areaA.getId()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void areasKeepTheirTableCapacity() throws Exception {
        // Zones 1 and 2 (and areas without a zone) hold 6 tables, zone 3 holds 12.
        StringBuilder created = new StringBuilder();
        for (int i = 1; i <= 7; i++) {
            if (i > 1) created.append(',');
            created.append(
                    """
                    {"areaId":"%s","code":"FP-C%d","seats":2,"x":%d,"y":20,"w":4,"h":4,"rotation":0,"shape":"RECT"}
                    """
                            .formatted(areaA.getId(), i, i * 5));
        }
        save("{\"created\":[" + created + "]}")
                .andExpect(status().isConflict())
                .andExpect(
                        jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("6 bàn")));
        assertThat(tables.findByAreaId(areaA.getId())).isEmpty();
    }

    @Test
    void onlyManagersEditTheFloorPlan() throws Exception {
        saveUser("fp-waiter@restosphere.test", Role.WAITER);
        mockMvc.perform(
                        put(URL).header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer("fp-waiter@restosphere.test"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk());
    }

    @Test
    void tablesCanBeAddedToAreasWithoutALegacyZone() throws Exception {
        String body =
                mockMvc.perform(
                                post("/api/v1/tables")
                                        .header(HttpHeaders.AUTHORIZATION, token)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"code\":\"FP-N\",\"areaId\":\"%s\",\"capacity\":4}"
                                                        .formatted(areaA.getId())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat((Object) JsonPath.read(body, "$.code")).isEqualTo("FP-N");
    }

    private ResultActions save(String json) throws Exception {
        return mockMvc.perform(
                put(URL).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json));
    }

    private static String tablesOnly(String layouts) {
        return "{\"tables\":[" + layouts + "]}";
    }

    private static String layout(
            UUID id,
            Area area,
            String code,
            int seats,
            double x,
            double y,
            int rotation,
            String shape) {
        return """
                {"id":"%s","areaId":"%s","code":"%s","seats":%d,"x":%s,"y":%s,"w":5,"h":4,"rotation":%d,"shape":"%s"}
                """
                .formatted(id, area.getId(), code, seats, x, y, rotation, shape);
    }

    private List<Map<String, Object>> managerTables() throws Exception {
        String body =
                mockMvc.perform(
                                get("/api/v1/manager/tables")
                                        .header(HttpHeaders.AUTHORIZATION, token))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return JsonPath.read(body, "$");
    }

    private static Map<String, Object> byCode(List<Map<String, Object>> list, String code) {
        return list.stream().filter(t -> code.equals(t.get("code"))).findFirst().orElseThrow();
    }

    private void openSession(RestaurantTable table) {
        Bill bill = new Bill();
        bill.setCode("FP-" + UUID.randomUUID().toString().substring(0, 8));
        persist(bill);
        TableSession s = new TableSession();
        s.setBill(bill);
        s.setTable(table);
        s.setGuestCount(2);
        s.setStartedAt(Instant.now());
        s.setStatus(TableSession.Status.OPEN);
        persist(s);
    }

    private <T> T persist(T entity) {
        tx.executeWithoutResult(s -> em.persist(entity));
        created.add(entity);
        return entity;
    }

    private static Object idOf(Object entity) {
        if (entity instanceof Bill b) return b.getId();
        if (entity instanceof TableSession s) return s.getId();
        if (entity instanceof RestaurantTable t) return t.getId();
        throw new IllegalArgumentException(entity.getClass().getName());
    }

    private static Area area(String name) {
        Area a = new Area();
        a.setName(name);
        return a;
    }

    private static RestaurantTable table(String code, Area area, TableStatus status) {
        RestaurantTable t = new RestaurantTable();
        t.setCode(code);
        t.setArea(area);
        t.setCapacity(4);
        t.setStatus(status);
        return t;
    }

    void cleanUsers() {
        auditLogs.deleteAll();
        refreshTokens.deleteAll();
        users.deleteAll();
    }

    private Employee saveUser(String email, Role role) {
        Employee u = new Employee();
        u.setEmail(email);
        u.setPasswordHash(passwordEncoder.encode(PASSWORD));
        u.setFullName(role.name());
        u.setRole(role);
        return users.save(u);
    }

    private String bearer(String email) throws Exception {
        String body =
                mockMvc.perform(
                                post("/api/v1/auth/login")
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
