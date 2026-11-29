package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.entity.TableSession;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class CashierRequestApiIntegrationTests extends CashierApiTestBase {
    @Override
    String prefix() {
        return "c6";
    }

    @AfterEach
    void removeKitchenNotifications() {
        tx.executeWithoutResult(
                s ->
                        em.createQuery("delete from Notification where kind = 'ITEM_CANCELLED'")
                                .executeUpdate());
    }

    private long version(Fixture f) {
        return tx.execute(s -> em.find(Bill.class, f.bill().getId()).getVersion());
    }

    private String removePath(Fixture f, OrderItem item) {
        return "/bills/" + f.bill().getId() + "/items/" + item.getId() + "/remove";
    }

    private String removeBody(long billVersion, String reason) {
        return "{\"billVersion\":%d,\"reason\":\"%s\"}".formatted(billVersion, reason);
    }

    private OrderItem.Status itemStatus(OrderItem item) {
        return tx.execute(s -> em.find(OrderItem.class, item.getId()).getStatus());
    }

    private long kitchenCancellations() {
        return count(
                "select count(n) from Notification n where n.kind = 'ITEM_CANCELLED'"
                        + " and n.audienceRole = :p0",
                Role.KITCHEN);
    }

    private String pay(Fixture f, long amount, String key) throws Exception {
        String body =
                created(
                        call(
                                HttpMethod.POST,
                                "/bills/" + f.bill().getId() + "/payments/cash",
                                cashierToken,
                                "{\"billVersion\":%d,\"amount\":%d,\"tendered\":%d,\"idempotencyKey\":\"%s\"}"
                                        .formatted(version(f), amount, amount, key)));
        return this.<String>json(body, "$.id");
    }

    @Test
    void authIsEnforced() throws Exception {
        Fixture f = billFixture();
        call(HttpMethod.POST, removePath(f, f.item()), null, removeBody(0, "r"))
                .andExpect(status().isUnauthorized());
        call(HttpMethod.POST, removePath(f, f.item()), waiterToken, removeBody(0, "r"))
                .andExpect(status().isForbidden());
        call(
                        HttpMethod.POST,
                        "/bills/" + f.bill().getId() + "/return-payment-request",
                        waiterToken,
                        "{\"billVersion\":0,\"reason\":\"r\"}")
                .andExpect(status().isForbidden());
    }

    @Test
    void removedRequestEndpointsReturnNotFound() throws Exception {
        Fixture f = billFixture();
        call(HttpMethod.GET, "/requests", cashierToken, null).andExpect(status().isNotFound());
        call(
                        HttpMethod.POST,
                        "/bills/" + f.bill().getId() + "/adjustment-requests",
                        cashierToken,
                        "{\"itemId\":\"%s\",\"reason\":\"r\"}".formatted(f.item().getId()))
                .andExpect(status().isNotFound());
        call(HttpMethod.POST, "/requests/" + UUID.randomUUID() + "/withdraw", cashierToken, null)
                .andExpect(status().isNotFound());
    }

    @Test
    void removedDiscountEndpointsReturnNotFound() throws Exception {
        Fixture f = billFixture();
        String path = "/bills/" + f.bill().getId() + "/discount";
        String body =
                "{\"billVersion\":%d,\"discount\":{\"mode\":\"PERCENT\",\"value\":10,\"reason\":\"regular\"}}"
                        .formatted(version(f));
        call(HttpMethod.PUT, path, cashierToken, body).andExpect(status().isNotFound());
        call(HttpMethod.DELETE, path + "?billVersion=" + version(f), cashierToken, null)
                .andExpect(status().isNotFound());
        call(HttpMethod.POST, path + "-requests", cashierToken, body)
                .andExpect(status().isNotFound());
    }

    @Test
    void removedPaymentVoidEndpointReturnsNotFound() throws Exception {
        Fixture f = billFixture();
        openShift(cashierToken, 0);
        String paymentId = pay(f, 1000, "c6-removed-void");
        call(
                        HttpMethod.POST,
                        "/payments/" + paymentId + "/void-requests",
                        cashierToken,
                        "{\"reason\":\"guest paid twice\"}")
                .andExpect(status().isNotFound());
    }

    @Test
    void removeVoidsTheLineRecalculatesAndAuditsTheReason() throws Exception {
        Fixture f = billFixture();
        OrderItem extra = item(f.order(), f.menu(), OrderItem.Status.SERVED);
        long before = revision();

        String res =
                ok(
                        call(
                                HttpMethod.POST,
                                removePath(f, extra),
                                cashierToken,
                                removeBody(version(f), "khách đổi ý")));

        assertThat(itemStatus(extra)).isEqualTo(OrderItem.Status.VOIDED);
        assertThat(itemStatus(f.item())).isEqualTo(OrderItem.Status.SERVED);
        assertThat(this.<Number>json(res, "$.totals.total").longValue()).isEqualTo(100000L);
        List<String> history = json(res, "$.history[*].text");
        assertThat(history).anyMatch(d -> d.contains("khách đổi ý"));
        assertThat(revision()).isEqualTo(before + 1);
        assertThat(auditCount("remove-bill-line")).isEqualTo(1);
        assertThat(kitchenCancellations()).isZero();
    }

    @Test
    void removingAKitchenLineNotifiesTheKitchen() throws Exception {
        Fixture f = billFixture();
        OrderItem cooking = item(f.order(), f.menu(), OrderItem.Status.PREPARING);

        ok(
                call(
                        HttpMethod.POST,
                        removePath(f, cooking),
                        cashierToken,
                        removeBody(version(f), "hết nguyên liệu")));

        assertThat(itemStatus(cooking)).isEqualTo(OrderItem.Status.VOIDED);
        assertThat(kitchenCancellations()).isEqualTo(1);
    }

    @Test
    void invalidLinesAndReasonsAreRejected() throws Exception {
        Fixture f = billFixture();
        item(f.order(), f.menu(), OrderItem.Status.SERVED);
        Fixture other = billFixture();
        OrderItem cancelled = item(f.order(), f.menu(), OrderItem.Status.CANCELLED);

        call(
                        HttpMethod.POST,
                        removePath(f, other.item()),
                        cashierToken,
                        removeBody(version(f), "r"))
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, removePath(f, cancelled), cashierToken, removeBody(version(f), "r"))
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, removePath(f, f.item()), cashierToken, removeBody(version(f), " "))
                .andExpect(status().isBadRequest());
        call(
                        HttpMethod.POST,
                        removePath(f, f.item()),
                        cashierToken,
                        removeBody(version(f), "x".repeat(501)))
                .andExpect(status().isBadRequest());
        assertThat(itemStatus(f.item())).isEqualTo(OrderItem.Status.SERVED);
    }

    @Test
    void staleVersionLastLineAndPaidBillAreConflicts() throws Exception {
        Fixture f = billFixture();
        call(HttpMethod.POST, removePath(f, f.item()), cashierToken, removeBody(version(f), "r"))
                .andExpect(status().isConflict());

        OrderItem extra = item(f.order(), f.menu(), OrderItem.Status.SERVED);
        call(HttpMethod.POST, removePath(f, extra), cashierToken, removeBody(version(f) + 4, "r"))
                .andExpect(status().isConflict());

        openShift(cashierToken, 0);
        pay(f, 1000, "c6-remove-paid");
        call(HttpMethod.POST, removePath(f, extra), cashierToken, removeBody(version(f), "r"))
                .andExpect(status().isConflict());
        assertThat(itemStatus(extra)).isEqualTo(OrderItem.Status.SERVED);
    }

    @Test
    void removeCancelsThePendingPayosLink() throws Exception {
        Fixture f = billFixture();
        OrderItem extra = item(f.order(), f.menu(), OrderItem.Status.SERVED);
        openShift(cashierToken, 0);
        created(
                call(
                        HttpMethod.POST,
                        "/bills/" + f.bill().getId() + "/payos-link",
                        cashierToken,
                        "{\"billVersion\":%d}".formatted(version(f))));

        ok(call(HttpMethod.POST, removePath(f, extra), cashierToken, removeBody(version(f), "r")));

        List<Payment.Status> statuses =
                tx.execute(
                        s ->
                                em.createQuery(
                                                "select p.status from Payment p where p.bill.id = :id",
                                                Payment.Status.class)
                                        .setParameter("id", f.bill().getId())
                                        .getResultList());
        assertThat(statuses).containsExactly(Payment.Status.CANCELLED);
    }

    @Test
    void returnPaymentRequestGivesTheBillBackToTheWaiter() throws Exception {
        Fixture f = billFixture();
        String path = "/bills/" + f.bill().getId() + "/return-payment-request";
        long before = revision();
        call(
                        HttpMethod.POST,
                        path,
                        cashierToken,
                        "{\"billVersion\":%d,\"reason\":\" \"}".formatted(version(f)))
                .andExpect(status().isBadRequest());
        call(
                        HttpMethod.POST,
                        path,
                        cashierToken,
                        "{\"billVersion\":%d,\"reason\":\"r\"}".formatted(version(f) + 4))
                .andExpect(status().isConflict());
        assertThat(revision()).isEqualTo(before);

        String res =
                ok(
                        call(
                                HttpMethod.POST,
                                path,
                                cashierToken,
                                "{\"billVersion\":%d,\"reason\":\"guest wants more\"}"
                                        .formatted(version(f))));
        assertThat(this.<String>json(res, "$.status")).isEqualTo("UNPAID");
        assertThat(revision()).isEqualTo(before + 1);
        assertThat(auditCount("return-payment-request")).isEqualTo(1);
        TableSession session = tx.execute(s -> em.find(TableSession.class, f.session().getId()));
        assertThat(session.getStatus()).isEqualTo(TableSession.Status.OPEN);
        Bill reloaded = tx.execute(s -> em.find(Bill.class, f.bill().getId()));
        assertThat(reloaded.getRequestedAt()).isNull();

        call(
                        HttpMethod.POST,
                        path,
                        cashierToken,
                        "{\"billVersion\":%d,\"reason\":\"r\"}".formatted(version(f)))
                .andExpect(status().isConflict());
        call(HttpMethod.POST, path, cashierToken, "{\"reason\":\"r\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void returnPaymentRequestIsBlockedByPayments() throws Exception {
        Fixture f = billFixture();
        openShift(cashierToken, 0);
        pay(f, 1000, "c6-ret");
        call(
                        HttpMethod.POST,
                        "/bills/" + f.bill().getId() + "/return-payment-request",
                        cashierToken,
                        "{\"billVersion\":%d,\"reason\":\"r\"}".formatted(version(f)))
                .andExpect(status().isConflict());
    }
}
