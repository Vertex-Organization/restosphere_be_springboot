package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.vertex.restosphere.common.enums.MenuItemStatus;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.MenuItem;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/** T12: a menu-status request from the kitchen reaches the manager, who decides it. */
class MenuStatusApprovalFlowTests extends KitchenApiTestBase {
    String managerToken;

    @Override
    String prefix() {
        return "msa";
    }

    MenuItem dish(String name) {
        return menu(name);
    }

    String managerToken() throws Exception {
        if (managerToken == null) {
            saveUser("msa-manager@restosphere.test", Role.MANAGER);
            managerToken = bearer("msa-manager@restosphere.test");
        }
        return managerToken;
    }

    String approvals(String query) throws Exception {
        return mockMvc.perform(
                        get("/api/v1/manager/approvals" + query)
                                .header(HttpHeaders.AUTHORIZATION, managerToken()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    String pendingIdOf(MenuItem m) throws Exception {
        List<String> ids =
                JsonPath.read(
                        approvals("?status=PENDING"), "$[?(@.targetId=='" + m.getId() + "')].id");
        return ids.getFirst();
    }

    @Test
    void theManagerSeesEveryKindOfRequestNotJustItemCancels() throws Exception {
        MenuItem m = dish("MSA Cua");
        created(
                call(
                        org.springframework.http.HttpMethod.POST,
                        "/menu-requests",
                        kitchenToken,
                        "{\"menuItemId\":\"%s\",\"status\":\"SOLD_OUT\"}".formatted(m.getId())));

        String all = approvals("");
        List<String> types = JsonPath.read(all, "$[*].type");
        assertThat(types).contains("MENU_STATUS");
        assertThat(approvals("?type=CANCEL_ITEM")).doesNotContain("MENU_STATUS");
        List<String> labels = JsonPath.read(all, "$[?(@.type=='MENU_STATUS')].targetLabel");
        assertThat(String.join(" ", labels)).contains("MSA Cua");
        List<String> asked = JsonPath.read(all, "$[?(@.type=='MENU_STATUS')].menuStatus");
        assertThat(asked).contains("SOLD_OUT");
    }

    @Test
    void approvingAMenuRequestChangesTheDishAndTellsTheKitchen() throws Exception {
        MenuItem m = dish("MSA Canh");
        created(
                call(
                        org.springframework.http.HttpMethod.POST,
                        "/menu-requests",
                        kitchenToken,
                        "{\"menuItemId\":\"%s\",\"status\":\"SOLD_OUT\"}".formatted(m.getId())));
        String id = pendingIdOf(m);

        mockMvc.perform(
                        post("/api/v1/manager/approvals/" + id + "/decision")
                                .header(HttpHeaders.AUTHORIZATION, managerToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"approve\":true,\"reason\":\"Đồng ý, hết hàng\"}"))
                .andExpect(status().isOk());

        MenuItemStatus now = tx.execute(s -> em.find(MenuItem.class, m.getId()).getStatus());
        assertThat(now).isEqualTo(MenuItemStatus.SOLD_OUT);
        String list = approvals("?status=APPROVED");
        assertThat(list).contains(m.getId().toString());
        assertThat(
                        count(
                                "select count(n) from Notification n where n.kind = 'REQUEST_DECIDED' and"
                                + " n.audienceRole = com.vertex.restosphere.common.enums.Role.KITCHEN"))
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    void rejectingNeedsAReasonAndLeavesTheDishAlone() throws Exception {
        MenuItem m = dish("MSA Goi");
        created(
                call(
                        org.springframework.http.HttpMethod.POST,
                        "/menu-requests",
                        kitchenToken,
                        "{\"menuItemId\":\"%s\",\"status\":\"SOLD_OUT\"}".formatted(m.getId())));
        String id = pendingIdOf(m);

        mockMvc.perform(
                        post("/api/v1/manager/approvals/" + id + "/decision")
                                .header(HttpHeaders.AUTHORIZATION, managerToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"approve\":false,\"reason\":\"ab\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(
                        post("/api/v1/manager/approvals/" + id + "/decision")
                                .header(HttpHeaders.AUTHORIZATION, managerToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"approve\":false,\"reason\":\"Vẫn còn nguyên liệu\"}"))
                .andExpect(status().isOk());

        MenuItemStatus now = tx.execute(s -> em.find(MenuItem.class, m.getId()).getStatus());
        assertThat(now).isEqualTo(MenuItemStatus.AVAILABLE);
    }
}
