package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.entity.TableSession;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class WaiterCancelItemApiIntegrationTests extends CashierApiTestBase {
    @Override
    String prefix() {
        return "w5";
    }

    @AfterEach
    void removeKitchenNotifications() {
        tx.executeWithoutResult(
                s ->
                        em.createQuery("delete from Notification where kind = 'ITEM_CANCELLED'")
                                .executeUpdate());
    }

    private ResultActions postTo(String path, String token, String json) throws Exception {
        var req = post(path).contentType(MediaType.APPLICATION_JSON).content(json);
        if (token != null) {
            req = req.header(HttpHeaders.AUTHORIZATION, token);
        }
        return mockMvc.perform(req);
    }

    private ResultActions cancel(Fixture f, OrderItem item, String token, String reason)
            throws Exception {
        return postTo(
                "/api/v1/waiter/sessions/"
                        + f.session().getId()
                        + "/items/"
                        + item.getId()
                        + "/cancel",
                token,
                "{\"reason\":\"%s\"}".formatted(reason));
    }

    private Fixture orderingFixture() {
        Fixture f = billFixture();
        tx.executeWithoutResult(
                s -> {
                    em.find(TableSession.class, f.session().getId())
                            .setStatus(TableSession.Status.OPEN);
                    em.find(Bill.class, f.bill().getId()).setRequestedAt(null);
                });
        return f;
    }

    private OrderItem.Status itemStatus(OrderItem item) {
        return tx.execute(s -> em.find(OrderItem.class, item.getId()).getStatus());
    }

    private BigDecimal subtotal(Fixture f) {
        return tx.execute(s -> em.find(Bill.class, f.bill().getId()).getSubtotal());
    }

    private long kitchenCancellations() {
        return count(
                "select count(n) from Notification n where n.kind = 'ITEM_CANCELLED'"
                        + " and n.audienceRole = :p0 and n.title = 'Món đã bị hủy'",
                Role.KITCHEN);
    }

    @Test
    void authIsEnforced() throws Exception {
        Fixture f = orderingFixture();
        OrderItem sent = item(f.order(), f.menu(), OrderItem.Status.SUBMITTED);
        cancel(f, sent, null, "r").andExpect(status().isUnauthorized());
        cancel(f, sent, cashierToken, "r").andExpect(status().isForbidden());
        assertThat(itemStatus(sent)).isEqualTo(OrderItem.Status.SUBMITTED);
    }

    @Test
    void cancelSubmittedItemRecalculatesNotifiesKitchenAndAudits() throws Exception {
        Fixture f = orderingFixture();
        OrderItem sent = item(f.order(), f.menu(), OrderItem.Status.SUBMITTED);
        long before = revision();

        ok(cancel(f, sent, waiterToken, "khách đổi món"));

        assertThat(itemStatus(sent)).isEqualTo(OrderItem.Status.CANCELLED);
        assertThat(subtotal(f)).isEqualByComparingTo("100000");
        assertThat(kitchenCancellations()).isEqualTo(1);
        assertThat(auditCount("cancel-item")).isEqualTo(1);
        assertThat(revision()).isEqualTo(before + 1);
    }

    @Test
    void itemsTheKitchenStartedCannotBeCancelled() throws Exception {
        Fixture f = orderingFixture();
        for (OrderItem.Status started :
                List.of(
                        OrderItem.Status.PREPARING,
                        OrderItem.Status.READY,
                        OrderItem.Status.SERVED)) {
            OrderItem item = item(f.order(), f.menu(), started);
            cancel(f, item, waiterToken, "r")
                    .andExpect(status().isConflict())
                    .andExpect(
                            r ->
                                    assertThat(r.getResponse().getContentAsString())
                                            .contains(
                                                    "Bếp đã bắt đầu làm món này, không thể hủy."));
            assertThat(itemStatus(item)).isEqualTo(started);
        }
        assertThat(kitchenCancellations()).isZero();
    }

    @Test
    void reasonIsRequiredAndLimited() throws Exception {
        Fixture f = orderingFixture();
        OrderItem sent = item(f.order(), f.menu(), OrderItem.Status.SUBMITTED);
        cancel(f, sent, waiterToken, " ").andExpect(status().isBadRequest());
        cancel(f, sent, waiterToken, "x".repeat(501)).andExpect(status().isBadRequest());
        assertThat(itemStatus(sent)).isEqualTo(OrderItem.Status.SUBMITTED);
    }

    @Test
    void cancelDropsThePendingPayosLink() throws Exception {
        Fixture f = billFixture();
        openShift(cashierToken, 0);
        long version = tx.execute(s -> em.find(Bill.class, f.bill().getId()).getVersion());
        created(
                call(
                        HttpMethod.POST,
                        "/bills/" + f.bill().getId() + "/payos-link",
                        cashierToken,
                        "{\"billVersion\":%d}".formatted(version)));
        tx.executeWithoutResult(
                s ->
                        em.find(TableSession.class, f.session().getId())
                                .setStatus(TableSession.Status.OPEN));
        OrderItem sent = item(f.order(), f.menu(), OrderItem.Status.SUBMITTED);

        ok(cancel(f, sent, waiterToken, "r"));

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
    void staffCommandCancelsItemWithSummary() throws Exception {
        Fixture f = orderingFixture();
        OrderItem sent = item(f.order(), f.menu(), OrderItem.Status.SUBMITTED);
        String body =
                ok(
                        postTo(
                                "/api/v1/workspaces/staff/commands",
                                waiterToken,
                                "{\"type\":\"cancel-item\",\"sessionId\":\"%s\",\"itemId\":\"%s\",\"reason\":\"r\"}"
                                        .formatted(f.session().getId(), sent.getId())));
        assertThat(this.<String>json(body, "$.summary")).isEqualTo("Đã hủy món.");
        assertThat(itemStatus(sent)).isEqualTo(OrderItem.Status.CANCELLED);
    }

    @Test
    void removedCancelRequestEndpointsAreGone() throws Exception {
        Fixture f = orderingFixture();
        OrderItem sent = item(f.order(), f.menu(), OrderItem.Status.SUBMITTED);
        postTo(
                        "/api/v1/waiter/sessions/"
                                + f.session().getId()
                                + "/items/"
                                + sent.getId()
                                + "/cancel-request",
                        waiterToken,
                        "{\"reason\":\"r\"}")
                .andExpect(status().isNotFound());
        postTo(
                        "/api/v1/workspaces/staff/commands",
                        waiterToken,
                        "{\"type\":\"request-cancel\",\"sessionId\":\"%s\",\"itemId\":\"%s\",\"reason\":\"r\"}"
                                .formatted(f.session().getId(), sent.getId()))
                .andExpect(status().isBadRequest());
        assertThat(itemStatus(sent)).isEqualTo(OrderItem.Status.SUBMITTED);
    }
}
