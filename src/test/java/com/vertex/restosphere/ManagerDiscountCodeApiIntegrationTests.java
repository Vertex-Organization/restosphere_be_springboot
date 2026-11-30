package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.DiscountCode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class ManagerDiscountCodeApiIntegrationTests extends CashierApiTestBase {
    private static final String URL = "/api/v1/manager/discount-codes";
    private static final String STARTS = "2020-01-01T00:00:00Z";
    private static final String ENDS = "2099-01-01T00:00:00Z";

    String managerToken;

    @Override
    String prefix() {
        return "mdc";
    }

    @BeforeEach
    void managerLogin() throws Exception {
        saveUser("mdc-manager@restosphere.test", Role.MANAGER);
        managerToken = bearer("mdc-manager@restosphere.test");
    }

    @AfterEach
    void cleanCodes() {
        tx.executeWithoutResult(
                s -> {
                    em.createQuery("delete from DiscountCodeRedemption").executeUpdate();
                    em.createQuery(
                                    "update Bill b set b.discountCode = null, b.discountCustomer ="
                                            + " null")
                            .executeUpdate();
                    em.createQuery("delete from DiscountCode").executeUpdate();
                });
    }

    private ResultActions send(HttpMethod method, String path, String token, String json)
            throws Exception {
        var req = request(method, URL + path);
        if (token != null) {
            req = req.header(HttpHeaders.AUTHORIZATION, token);
        }
        if (json != null) {
            req = req.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mockMvc.perform(req);
    }

    private static String create(String code, String mode, String value, String extra) {
        return "{\"code\":\"%s\",\"mode\":\"%s\",\"value\":%s,\"startsAt\":\"%s\",\"endsAt\":\"%s\"%s}"
                .formatted(code, mode, value, STARTS, ENDS, extra);
    }

    private static String update(String mode, String value, String extra) {
        return "{\"mode\":\"%s\",\"value\":%s,\"startsAt\":\"%s\",\"endsAt\":\"%s\"%s}"
                .formatted(mode, value, STARTS, ENDS, extra);
    }

    private String createOk(String code) throws Exception {
        return json(
                created(send(HttpMethod.POST, "", managerToken, create(code, "PERCENT", "10", ""))),
                "$.id");
    }

    private DiscountCode reload(String id) {
        return tx.execute(s -> em.find(DiscountCode.class, UUID.fromString(id)));
    }

    @Test
    void onlyAdminAndManagerCanUseIt() throws Exception {
        send(HttpMethod.GET, "", null, null).andExpect(status().isUnauthorized());
        send(HttpMethod.GET, "", cashierToken, null).andExpect(status().isForbidden());
        send(HttpMethod.GET, "", waiterToken, null).andExpect(status().isForbidden());
        send(HttpMethod.POST, "", cashierToken, create("ABC", "PERCENT", "10", ""))
                .andExpect(status().isForbidden());
        saveUser("mdc-admin@restosphere.test", Role.ADMIN);
        send(HttpMethod.GET, "", bearer("mdc-admin@restosphere.test"), null)
                .andExpect(status().isOk());
    }

    @Test
    void createNormalizesTheCodeAndAppliesDefaults() throws Exception {
        String body =
                created(
                        send(
                                HttpMethod.POST,
                                "",
                                managerToken,
                                create("  summer10 ", "PERCENT", "10", ",\"maxDiscount\":50000")));

        assertThat(this.<String>json(body, "$.code")).isEqualTo("SUMMER10");
        assertThat(this.<String>json(body, "$.mode")).isEqualTo("PERCENT");
        assertThat(this.<Number>json(body, "$.minSubtotal").intValue()).isZero();
        assertThat(this.<Number>json(body, "$.maxDiscount").intValue()).isEqualTo(50000);
        assertThat(this.<Number>json(body, "$.usedCount").intValue()).isZero();
        assertThat(this.<Boolean>json(body, "$.active")).isTrue();
        assertThat(this.<Boolean>json(body, "$.memberOnly")).isFalse();
        assertThat(this.<String>json(body, "$.createdBy"))
                .isNotNull();
        List<Map<String, Object>> list =
                json(ok(send(HttpMethod.GET, "", managerToken, null)), "$");
        assertThat(list).extracting(m -> m.get("code")).contains("SUMMER10");
    }

    @Test
    void createRejectsInvalidInput() throws Exception {
        for (String bad : List.of("AB", "ABC-123", "ÁBCD", "A".repeat(31), "   ")) {
            send(HttpMethod.POST, "", managerToken, create(bad, "PERCENT", "10", ""))
                    .andExpect(status().isBadRequest());
        }
        send(HttpMethod.POST, "", managerToken, create("NEWONE", "PERCENT", "0", ""))
                .andExpect(status().isBadRequest());
        send(HttpMethod.POST, "", managerToken, create("NEWONE", "PERCENT", "100.5", ""))
                .andExpect(status().isBadRequest());
        send(HttpMethod.POST, "", managerToken, create("NEWONE", "AMOUNT", "1000.5", ""))
                .andExpect(status().isBadRequest());
        send(
                        HttpMethod.POST,
                        "",
                        managerToken,
                        create("NEWONE", "AMOUNT", "1000", ",\"maxDiscount\":500"))
                .andExpect(status().isBadRequest());
        send(
                        HttpMethod.POST,
                        "",
                        managerToken,
                        create("NEWONE", "PERCENT", "10", ",\"usageLimit\":0"))
                .andExpect(status().isBadRequest());
        send(
                        HttpMethod.POST,
                        "",
                        managerToken,
                        create("NEWONE", "PERCENT", "10", ",\"minSubtotal\":-1"))
                .andExpect(status().isBadRequest());
        send(
                        HttpMethod.POST,
                        "",
                        managerToken,
                        "{\"code\":\"NEWONE\",\"mode\":\"PERCENT\",\"value\":10,\"startsAt\":\"%s\",\"endsAt\":\"%s\"}"
                                .formatted(ENDS, STARTS))
                .andExpect(status().isBadRequest());
        send(HttpMethod.POST, "", managerToken, "{\"code\":\"NEWONE\"}")
                .andExpect(status().isBadRequest());
        assertThat(count("select count(c) from DiscountCode c")).isZero();
    }

    @Test
    void duplicateCodeIs409() throws Exception {
        createOk("DUPCODE");
        send(HttpMethod.POST, "", managerToken, create("dupcode", "AMOUNT", "5000", ""))
                .andExpect(status().isConflict());
    }

    @Test
    void updateChangesTheRulesButNotTheCode() throws Exception {
        String id = createOk("EDITME");

        String body =
                ok(
                        send(
                                HttpMethod.PUT,
                                "/" + id,
                                managerToken,
                                update(
                                        "AMOUNT",
                                        "20000",
                                        ",\"minSubtotal\":100000,\"usageLimit\":5,\"memberOnly\":true")));

        assertThat(this.<String>json(body, "$.code")).isEqualTo("EDITME");
        assertThat(this.<String>json(body, "$.mode")).isEqualTo("AMOUNT");
        assertThat(this.<Number>json(body, "$.value").intValue()).isEqualTo(20000);
        assertThat(this.<Number>json(body, "$.usageLimit").intValue()).isEqualTo(5);
        assertThat(this.<Boolean>json(body, "$.memberOnly")).isTrue();
        send(HttpMethod.PUT, "/" + id, managerToken, update("PERCENT", "101", ""))
                .andExpect(status().isBadRequest());
        send(HttpMethod.PUT, "/" + UUID.randomUUID(), managerToken, update("PERCENT", "10", ""))
                .andExpect(status().isNotFound());
    }

    @Test
    void usageLimitCannotDropBelowTheUsedCount() throws Exception {
        String id = createOk("USEDSOME");
        tx.executeWithoutResult(
                s -> em.find(DiscountCode.class, UUID.fromString(id)).setUsedCount(3));

        send(HttpMethod.PUT, "/" + id, managerToken, update("PERCENT", "10", ",\"usageLimit\":2"))
                .andExpect(status().isBadRequest());
        send(HttpMethod.PUT, "/" + id, managerToken, update("PERCENT", "10", ",\"usageLimit\":3"))
                .andExpect(status().isOk());
    }

    @Test
    void switchingActiveOffAndOn() throws Exception {
        String id = createOk("TOGGLE");

        ok(send(HttpMethod.PATCH, "/" + id + "/active", managerToken, "{\"active\":false}"));
        assertThat(reload(id).isActive()).isFalse();
        ok(send(HttpMethod.PATCH, "/" + id + "/active", managerToken, "{\"active\":true}"));
        assertThat(reload(id).isActive()).isTrue();
        send(HttpMethod.PATCH, "/" + id + "/active", managerToken, "{}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void anUnusedCodeCanBeDeleted() throws Exception {
        String id = createOk("DELETEME");

        send(HttpMethod.DELETE, "/" + id, managerToken, null).andExpect(status().isNoContent());

        assertThat(reload(id)).isNull();
        send(HttpMethod.DELETE, "/" + id, managerToken, null).andExpect(status().isNotFound());
    }

    @Test
    void aCodeThatWasUsedOrAppliedCannotBeDeleted() throws Exception {
        String used = createOk("USEDCODE");
        tx.executeWithoutResult(
                s -> em.find(DiscountCode.class, UUID.fromString(used)).setUsedCount(1));
        send(HttpMethod.DELETE, "/" + used, managerToken, null).andExpect(status().isConflict());

        String applied = createOk("APPLIEDCODE");
        Fixture f = billFixture();
        tx.executeWithoutResult(
                s ->
                        em.find(Bill.class, f.bill().getId())
                                .setDiscountCode(
                                        em.find(DiscountCode.class, UUID.fromString(applied))));
        send(HttpMethod.DELETE, "/" + applied, managerToken, null)
                .andExpect(status().isConflict());

        assertThat(reload(used)).isNotNull();
        assertThat(reload(applied)).isNotNull();
    }
}
