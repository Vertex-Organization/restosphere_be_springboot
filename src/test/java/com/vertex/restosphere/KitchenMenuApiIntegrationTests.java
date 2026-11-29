package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.common.enums.MenuItemStatus;
import com.vertex.restosphere.entity.MenuItem;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class KitchenMenuApiIntegrationTests extends KitchenApiTestBase {
    @Override
    String prefix() {
        return "k3";
    }

    private MenuItem reload(MenuItem m) {
        return tx.execute(s -> em.find(MenuItem.class, m.getId()));
    }

    private String statusBody(String status) {
        return "{\"status\":\"" + status + "\"}";
    }

    private String requestBody(Object menuItemId, String status) {
        return "{\"menuItemId\":\"" + menuItemId + "\",\"status\":\"" + status + "\"}";
    }

    @Test
    void authIsEnforcedOnEveryEndpoint() throws Exception {
        MenuItem m = menu("A");
        String id = m.getId().toString();
        call(HttpMethod.GET, "/menu-items", null, null).andExpect(status().isUnauthorized());
        call(HttpMethod.GET, "/menu-items", waiterToken, null).andExpect(status().isForbidden());
        call(HttpMethod.PATCH, "/menu-items/" + id + "/status", waiterToken, statusBody("SOLD_OUT"))
                .andExpect(status().isForbidden());
        assertThat(reload(m).getStatus()).isEqualTo(MenuItemStatus.AVAILABLE);
    }

    @Test
    void listMenuItemsShowsAllItemsWithStatus() throws Exception {
        MenuItem a = menu("K3 Alpha");
        MenuItem gone = menu("K3 Beta");
        gone.setStatus(MenuItemStatus.DISCONTINUED);
        persist(gone);

        String body = ok(call(HttpMethod.GET, "/menu-items", kitchenToken, null));
        List<Map<String, Object>> items = json(body, "$");
        Map<String, Object> first =
                items.stream()
                        .filter(i -> i.get("id").equals(a.getId().toString()))
                        .findFirst()
                        .orElseThrow();
        assertThat(first)
                .containsEntry("name", "K3 Alpha")
                .containsEntry("status", "AVAILABLE")
                .containsEntry("categoryId", a.getCategory().getId().toString());
        assertThat(first.get("updatedAt")).isNotNull();
        assertThat(items)
                .anyMatch(
                        i ->
                                i.get("id").equals(gone.getId().toString())
                                        && i.get("status").equals("DISCONTINUED"));
    }

    @Test
    void setStatusChangesMenuNotifiesWaiterBumpsRevisionAndAudits() throws Exception {
        MenuItem m = menu("K3 Pho");
        long rev = revision();

        String body =
                ok(
                        call(
                                HttpMethod.PATCH,
                                "/menu-items/" + m.getId() + "/status",
                                kitchenToken,
                                statusBody("SOLD_OUT")));
        assertThat((String) json(body, "$.status")).isEqualTo("SOLD_OUT");
        assertThat((String) json(body, "$.id")).isEqualTo(m.getId().toString());
        assertThat(reload(m).getStatus()).isEqualTo(MenuItemStatus.SOLD_OUT);
        assertThat(revision()).isEqualTo(rev + 1);
        assertThat(
                        count(
                                "select count(n) from Notification n where n.kind ="
                                        + " 'MENU_AVAILABILITY' and n.audienceRole ="
                                        + " com.vertex.restosphere.common.enums.Role.WAITER and n.body"
                                        + " = 'K3 Pho' and n.path = :p0",
                                m.getId().toString()))
                .isEqualTo(1);
        assertThat(auditCount("set-menu-status")).isEqualTo(1);

        ok(
                call(
                        HttpMethod.PATCH,
                        "/menu-items/" + m.getId() + "/status",
                        kitchenToken,
                        statusBody("AVAILABLE")));
        assertThat(reload(m).getStatus()).isEqualTo(MenuItemStatus.AVAILABLE);
        assertThat(revision()).isEqualTo(rev + 2);
    }

    @Test
    void setStatusRejectsInvalidInputWithoutSideEffects() throws Exception {
        MenuItem m = menu("K3 A");
        MenuItem gone = menu("K3 Gone");
        gone.setStatus(MenuItemStatus.DISCONTINUED);
        gone = persist(gone);
        long rev = revision();
        String path = "/menu-items/" + m.getId() + "/status";

        call(HttpMethod.PATCH, path, kitchenToken, statusBody("DISCONTINUED"))
                .andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, path, kitchenToken, statusBody("BOGUS"))
                .andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, path, kitchenToken, "{}").andExpect(status().isBadRequest());
        call(
                        HttpMethod.PATCH,
                        "/menu-items/" + gone.getId() + "/status",
                        kitchenToken,
                        statusBody("AVAILABLE"))
                .andExpect(status().isBadRequest());
        call(
                        HttpMethod.PATCH,
                        "/menu-items/not-a-uuid/status",
                        kitchenToken,
                        statusBody("SOLD_OUT"))
                .andExpect(status().isBadRequest());
        call(
                        HttpMethod.PATCH,
                        "/menu-items/" + UUID.randomUUID() + "/status",
                        kitchenToken,
                        statusBody("SOLD_OUT"))
                .andExpect(status().isNotFound());

        assertThat(reload(m).getStatus()).isEqualTo(MenuItemStatus.AVAILABLE);
        assertThat(reload(gone).getStatus()).isEqualTo(MenuItemStatus.DISCONTINUED);
        assertThat(revision()).isEqualTo(rev);
        assertThat(auditCount("set-menu-status")).isZero();
    }

    @Test
    void removedMenuRequestEndpointsReturnNotFound() throws Exception {
        MenuItem m = menu("K3 Bun");
        call(HttpMethod.GET, "/menu-requests", kitchenToken, null).andExpect(status().isNotFound());
        call(HttpMethod.POST, "/menu-requests", kitchenToken, requestBody(m.getId(), "SOLD_OUT"))
                .andExpect(status().isNotFound());
        assertThat(reload(m).getStatus()).isEqualTo(MenuItemStatus.AVAILABLE);
    }
}
