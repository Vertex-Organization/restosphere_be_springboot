package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class CashierCloseZeroApiIntegrationTests extends CashierApiTestBase {
    @Override
    String prefix() {
        return "cz";
    }

    private String path(Fixture f) {
        return "/bills/" + f.bill().getId() + "/close-zero";
    }

    private Fixture zeroFixture() {
        Fixture f = billFixture();
        tx.executeWithoutResult(
                s -> {
                    Bill bill = em.find(Bill.class, f.bill().getId());
                    bill.setSubtotal(BigDecimal.ZERO);
                    bill.setTotal(BigDecimal.ZERO);
                    OrderItem item = em.find(OrderItem.class, f.item().getId());
                    item.setStatus(OrderItem.Status.REJECTED);
                });
        return f;
    }

    private Bill bill(Fixture f) {
        return tx.execute(
                s -> {
                    Bill b = em.find(Bill.class, f.bill().getId());
                    b.getSessions().size();
                    return b;
                });
    }

    @Test
    void authIsEnforced() throws Exception {
        Fixture f = zeroFixture();
        call(HttpMethod.POST, path(f), null, null).andExpect(status().isUnauthorized());
        call(HttpMethod.POST, path(f), waiterToken, null).andExpect(status().isForbidden());
    }

    @Test
    void closesAZeroBillWithoutCreatingAPayment() throws Exception {
        Fixture f = zeroFixture();
        openShift(cashierToken, 0);
        long revisionBefore = revision();

        String body = ok(call(HttpMethod.POST, path(f), cashierToken, null));

        assertThat(this.<String>json(body, "$.id")).isEqualTo(f.bill().getId().toString());
        Bill bill = bill(f);
        assertThat(bill.getStatus()).isEqualTo(Bill.Status.PAID);
        assertThat(bill.getPaidAt()).isNotNull();
        assertThat(
                        count(
                                "select count(p) from Payment p where p.bill.id = :p0",
                                f.bill().getId()))
                .isZero();
        TableSession session =
                tx.execute(s -> em.find(TableSession.class, f.session().getId()));
        assertThat(session.getStatus()).isEqualTo(TableSession.Status.CLOSED);
        RestaurantTable table = tx.execute(s -> em.find(RestaurantTable.class, f.table().getId()));
        assertThat(table.getStatus()).isEqualTo(TableStatus.CLEANING);
        assertThat(revision()).isGreaterThan(revisionBefore);
        assertThat(auditCount("close-zero-bill")).isEqualTo(1);
        assertThat(
                        count(
                                "select count(n) from Notification n where n.kind = 'PAYMENT' and"
                                        + " n.body = :p0",
                                bill.getCode()))
                .isEqualTo(1);
    }

    @Test
    void aBillWithAmountDueIsAConflict() throws Exception {
        Fixture f = billFixture();
        openShift(cashierToken, 0);

        String body =
                call(HttpMethod.POST, path(f), cashierToken, null)
                        .andExpect(status().isConflict())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        assertThat(body).contains("Hóa đơn còn số tiền phải thu.");
        assertThat(bill(f).getStatus()).isEqualTo(Bill.Status.OPEN);
    }

    @Test
    void aBillNotAwaitingPaymentIsAConflict() throws Exception {
        Fixture f = zeroFixture();
        openShift(cashierToken, 0);
        tx.executeWithoutResult(
                s ->
                        em.find(TableSession.class, f.session().getId())
                                .setStatus(TableSession.Status.OPEN));

        call(HttpMethod.POST, path(f), cashierToken, null).andExpect(status().isConflict());
        assertThat(bill(f).getStatus()).isEqualTo(Bill.Status.OPEN);
    }

    @Test
    void needsAnOpenShift() throws Exception {
        Fixture f = zeroFixture();

        call(HttpMethod.POST, path(f), cashierToken, null).andExpect(status().isConflict());
        assertThat(bill(f).getStatus()).isEqualTo(Bill.Status.OPEN);
    }
}
