package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.entity.Bill;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class CashierDiscountApiIntegrationTests extends CashierApiTestBase {
    @Override
    String prefix() {
        return "c5";
    }

    private String path(Fixture f) {
        return "/bills/" + f.bill().getId() + "/discount";
    }

    private long version(Fixture f) {
        return tx.execute(s -> em.find(Bill.class, f.bill().getId()).getVersion());
    }

    @Test
    void authIsEnforced() throws Exception {
        Fixture f = billFixture();
        call(HttpMethod.DELETE, path(f) + "?billVersion=0", null, null)
                .andExpect(status().isUnauthorized());
        call(HttpMethod.DELETE, path(f) + "?billVersion=0", waiterToken, null)
                .andExpect(status().isForbidden());
    }

    @Test
    void billWithPaymentIsNotEditable() throws Exception {
        Fixture f = billFixture();
        openShift(cashierToken, 0);
        created(
                call(
                        HttpMethod.POST,
                        "/bills/" + f.bill().getId() + "/payments/cash",
                        cashierToken,
                        "{\"billVersion\":%d,\"amount\":1000,\"tendered\":1000,\"idempotencyKey\":\"c5-pay\"}"
                                .formatted(version(f))));
        call(HttpMethod.DELETE, path(f) + "?billVersion=" + version(f), cashierToken, null)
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
}
