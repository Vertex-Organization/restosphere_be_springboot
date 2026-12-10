package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.Bill;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class CashierDiscountApiIntegrationTests extends CashierApiTestBase {
    @Override
    String prefix() {
        return "c5";
    }

    private String body(long version, String mode, long value, String reason) {
        return "{\"billVersion\":%d,\"discount\":{\"mode\":\"%s\",\"value\":%d,\"reason\":\"%s\"}}"
                .formatted(version, mode, value, reason);
    }

    private String path(Fixture f) {
        return "/bills/" + f.bill().getId() + "/discount";
    }

    private java.math.BigDecimal discountValueOf(Fixture f) {
        return tx.execute(s -> em.find(Bill.class, f.bill().getId()).getDiscountValue());
    }

    private long version(Fixture f) {
        return tx.execute(s -> em.find(Bill.class, f.bill().getId()).getVersion());
    }

    @Test
    void authIsEnforced() throws Exception {
        Fixture f = billFixture();
        call(HttpMethod.PUT, path(f), null, body(0, "AMOUNT", 1, "r"))
                .andExpect(status().isUnauthorized());
        call(HttpMethod.PUT, path(f), waiterToken, body(0, "AMOUNT", 1, "r"))
                .andExpect(status().isForbidden());
        call(HttpMethod.DELETE, path(f) + "?billVersion=0", waiterToken, null)
                .andExpect(status().isForbidden());
        call(HttpMethod.POST, path(f) + "-requests", waiterToken, body(0, "AMOUNT", 1, "r"))
                .andExpect(status().isForbidden());
    }

    @Test
    void aCashierCannotGrantADiscountDirectlyAtAnyAmount() throws Exception {
        Fixture f = billFixture();
        long v = version(f);
        long before = revision();
        for (String body :
                new String[] {
                    body(v, "PERCENT", 1, "tiny"),
                    body(v, "PERCENT", 10, "regular"),
                    body(v, "AMOUNT", 100, "small"),
                    body(v, "AMOUNT", 50000, "big")
                }) {
            call(HttpMethod.PUT, path(f), cashierToken, body).andExpect(status().isForbidden());
        }
        assertThat(discountValueOf(f)).isNull();
        assertThat(revision()).isEqualTo(before);
        assertThat(auditCount("apply-discount")).isZero();
    }

    @Test
    void theDirectEndpointRefusesBeforeLookingAtTheInput() throws Exception {
        Fixture f = billFixture();
        long v = version(f);
        call(HttpMethod.PUT, path(f), cashierToken, body(v, "AMOUNT", 5, "r"))
                .andExpect(status().isForbidden());
        call(HttpMethod.PUT, path(f), cashierToken, body(v + 9, "AMOUNT", 5, "r"))
                .andExpect(status().isForbidden());
        call(HttpMethod.PUT, path(f), cashierToken, body(v, "PERCENT", 101, "r"))
                .andExpect(status().isForbidden());
        call(HttpMethod.PUT, path(f), cashierToken, "{\"billVersion\":%d}".formatted(v))
                .andExpect(status().isBadRequest());
    }

    @Test
    void everyDiscountRequestGoesToTheManagerWhateverTheSize() throws Exception {
        for (String[] ask :
                new String[][] {{"PERCENT", "1"}, {"PERCENT", "10"}, {"AMOUNT", "100"}, {"PERCENT", "50"}}) {
            Fixture f = billFixture();
            String res =
                    created(
                            call(
                                    HttpMethod.POST,
                                    path(f) + "-requests",
                                    cashierToken,
                                    body(version(f), ask[0], Long.parseLong(ask[1]), "khach quen")));
            assertThat(this.<String>json(res, "$.type")).isEqualTo("DISCOUNT");
            assertThat(this.<String>json(res, "$.status")).isEqualTo("PENDING");
            assertThat(discountValueOf(f)).isNull();
        }
    }

    @Test
    void aBillThatAlreadyHasADiscountCodeCannotAlsoAskForADiscount() throws Exception {
        Fixture f = billFixture();
        tx.executeWithoutResult(
                s -> {
                    var code = new com.vertex.restosphere.entity.DiscountCode();
                    code.setCode("T10" + UUID.randomUUID().toString().substring(0, 6).toUpperCase());
                    code.setMode(com.vertex.restosphere.common.enums.DiscountMode.PERCENT);
                    code.setValue(new java.math.BigDecimal("10"));
                    code.setStartsAt(java.time.Instant.now().minusSeconds(3600));
                    code.setEndsAt(java.time.Instant.now().plusSeconds(3600));
                    em.persist(code);
                    em.find(Bill.class, f.bill().getId()).setDiscountCode(code);
                });

        call(
                        HttpMethod.POST,
                        path(f) + "-requests",
                        cashierToken,
                        body(version(f), "PERCENT", 5, "them"))
                .andExpect(status().isConflict());
        assertThat(
                        count(
                                "select count(a) from ApprovalRequest a where a.type = :p0 and"
                                        + " a.targetId = :p1",
                                ApprovalRequest.Type.DISCOUNT,
                                f.bill().getId()))
                .isZero();
    }
    @Test
    void staleVersionIsConflictAndBillWithPaymentIsNotEditable() throws Exception {
        Fixture f = billFixture();
        openShift(cashierToken, 0);
        call(
                        HttpMethod.POST,
                        path(f) + "-requests",
                        cashierToken,
                        body(version(f) + 9, "AMOUNT", 5, "r"))
                .andExpect(status().isConflict());
        created(
                call(
                        HttpMethod.POST,
                        "/bills/" + f.bill().getId() + "/payments/cash",
                        cashierToken,
                        "{\"billVersion\":%d,\"amount\":1000,\"tendered\":1000,\"idempotencyKey\":\"c5-pay\"}"
                                .formatted(version(f))));
        call(HttpMethod.DELETE, path(f) + "?billVersion=" + version(f), cashierToken, null)
                .andExpect(status().isConflict());
        call(
                        HttpMethod.POST,
                        path(f) + "-requests",
                        cashierToken,
                        body(version(f), "AMOUNT", 5, "r"))
                .andExpect(status().isConflict());
    }

    @Test
    void removeClearsTheDiscount() throws Exception {
        Fixture f = billFixture();
        // A discount the manager approved earlier sits on the bill.
        tx.executeWithoutResult(
                s -> {
                    Bill b = em.find(Bill.class, f.bill().getId());
                    b.setDiscountMode(com.vertex.restosphere.common.enums.DiscountMode.AMOUNT);
                    b.setDiscountValue(new java.math.BigDecimal("5000"));
                    b.setDiscount(new java.math.BigDecimal("5000"));
                    b.setTotal(new java.math.BigDecimal("95000"));
                });
        long newVersion = version(f);
        long before = revision();

        String res =
                ok(
                        call(
                                HttpMethod.DELETE,
                                path(f) + "?billVersion=" + newVersion,
                                cashierToken,
                                null));
        assertThat(this.<Number>json(res, "$.totals.discount").longValue()).isZero();
        assertThat(this.<Number>json(res, "$.totals.total").longValue()).isEqualTo(100000L);
        assertThat(revision()).isEqualTo(before + 1);
        assertThat(auditCount("remove-discount")).isEqualTo(1);
        call(HttpMethod.DELETE, path(f), cashierToken, null).andExpect(status().isBadRequest());
        call(HttpMethod.DELETE, path(f) + "?billVersion=1", cashierToken, null)
                .andExpect(status().isConflict());
    }

    @Test
    void requestCreatesPendingApprovalAndRejectsDuplicates() throws Exception {
        Fixture f = billFixture();
        long before = revision();
        String res =
                created(
                        call(
                                HttpMethod.POST,
                                path(f) + "-requests",
                                cashierToken,
                                body(version(f), "PERCENT", 20, "vip guest")));
        assertThat(this.<String>json(res, "$.type")).isEqualTo("DISCOUNT");
        assertThat(this.<String>json(res, "$.status")).isEqualTo("PENDING");
        assertThat(this.<String>json(res, "$.billId")).isEqualTo(f.bill().getId().toString());
        assertThat(this.<Number>json(res, "$.discount.amount").longValue()).isEqualTo(20000L);
        assertThat(this.<String>json(res, "$.reason")).isEqualTo("vip guest");
        assertThat(this.<String>json(res, "$.requestedBy")).isEqualTo(cashier.getId().toString());
        assertThat(revision()).isEqualTo(before + 1);
        assertThat(auditCount("request-discount")).isEqualTo(1);
        assertThat(
                        count(
                                "select count(a) from ApprovalRequest a where a.type = :p0 and"
                                        + " a.targetId = :p1",
                                ApprovalRequest.Type.DISCOUNT,
                                f.bill().getId()))
                .isEqualTo(1);

        call(
                        HttpMethod.POST,
                        path(f) + "-requests",
                        cashierToken,
                        body(version(f), "PERCENT", 30, "again"))
                .andExpect(status().isConflict());
        call(
                        HttpMethod.POST,
                        path(f) + "-requests",
                        cashierToken,
                        body(version(f), "PERCENT", 101, "r"))
                .andExpect(status().isBadRequest());
    }
}
