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

    // A served dish that costs nothing: the bill has a dish but 0đ to collect.
    private Fixture zeroFixture() {
        Fixture f = billFixture();
        tx.executeWithoutResult(
                s -> {
                    Bill bill = em.find(Bill.class, f.bill().getId());
                    bill.setSubtotal(BigDecimal.ZERO);
                    bill.setTotal(BigDecimal.ZERO);
                    OrderItem item = em.find(OrderItem.class, f.item().getId());
                    item.setUnitPrice(BigDecimal.ZERO);
                });
        return f;
    }

    // No dish at all: the guests left without ordering.
    private Fixture emptyFixture() {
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

    private org.springframework.test.web.servlet.ResultActions releaseTable(Fixture f)
            throws Exception {
        return mockMvc.perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/api/v1/workspaces/staff/commands")
                        .header(org.springframework.http.HttpHeaders.AUTHORIZATION, waiterToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(
                                "{\"type\":\"release-table\",\"sessionId\":\"%s\"}"
                                        .formatted(f.session().getId())));
    }

    @Test
    void aBillWithoutDishesIsTheWaitersToRelease() throws Exception {
        Fixture f = emptyFixture();
        openShift(cashierToken, 0);
        call(HttpMethod.POST, path(f), cashierToken, null).andExpect(status().isConflict());
        assertThat(bill(f).getStatus()).isEqualTo(Bill.Status.OPEN);

        releaseTable(f).andExpect(status().isOk());

        assertThat(bill(f).getStatus()).isEqualTo(Bill.Status.VOIDED);
        TableSession session = tx.execute(s -> em.find(TableSession.class, f.session().getId()));
        assertThat(session.getStatus()).isEqualTo(TableSession.Status.CLOSED);
        RestaurantTable table = tx.execute(s -> em.find(RestaurantTable.class, f.table().getId()));
        assertThat(table.getStatus()).isEqualTo(TableStatus.AVAILABLE);
    }

    @Test
    void theWaiterCannotReleaseATableThatHasDishes() throws Exception {
        Fixture f = billFixture();
        releaseTable(f).andExpect(status().isConflict());
        assertThat(bill(f).getStatus()).isEqualTo(Bill.Status.OPEN);
    }

    @Test
    void aMergedGroupWithoutDishesIsReleasedTogether() throws Exception {
        Fixture f = emptyFixture();
        RestaurantTable second = new RestaurantTable();
        second.setCode(prefix() + "-2-" + java.util.UUID.randomUUID().toString().substring(0, 8));
        second.setArea(f.area());
        second.setCapacity(4);
        second.setStatus(TableStatus.OCCUPIED);
        RestaurantTable secondTable = persist(second);
        TableSession sibling = new TableSession();
        sibling.setBill(em.find(Bill.class, f.bill().getId()));
        sibling.setTable(secondTable);
        sibling.setWaiter(f.session().getWaiter());
        sibling.setGuestCount(2);
        sibling.setStartedAt(java.time.Instant.now());
        TableSession siblingSession = persist(sibling);
        tx.executeWithoutResult(
                s -> em.find(Bill.class, f.bill().getId()).getSessions().add(siblingSession));

        releaseTable(f).andExpect(status().isOk());

        assertThat(bill(f).getStatus()).isEqualTo(Bill.Status.VOIDED);
        for (var id : java.util.List.of(f.session().getId(), siblingSession.getId())) {
            TableSession closed = tx.execute(s -> em.find(TableSession.class, id));
            assertThat(closed.getStatus()).isEqualTo(TableSession.Status.CLOSED);
        }
        RestaurantTable other = tx.execute(s -> em.find(RestaurantTable.class, secondTable.getId()));
        assertThat(other.getStatus()).isEqualTo(TableStatus.AVAILABLE);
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
        assertThat(count("select count(p) from Payment p where p.bill.id = :p0", f.bill().getId()))
                .isZero();
        TableSession session = tx.execute(s -> em.find(TableSession.class, f.session().getId()));
        assertThat(session.getStatus()).isEqualTo(TableSession.Status.CLOSED);
        RestaurantTable table = tx.execute(s -> em.find(RestaurantTable.class, f.table().getId()));
        assertThat(table.getStatus()).isEqualTo(TableStatus.CLEANING);
        assertThat(revision()).isGreaterThan(revisionBefore);
        assertThat(auditCount("close-zero-bill")).isEqualTo(1);
        assertThat(
                        count(
                                "select count(n) from Notification n where n.kind = 'PAYMENT' and"
                                        + " n.body = :p0",
                                "Bàn " + f.table().getCode() + " · " + bill.getCode()))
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
    void aBillWithoutWaiterRequestCanBeClosed() throws Exception {
        Fixture f = zeroFixture();
        openShift(cashierToken, 0);
        tx.executeWithoutResult(
                s ->
                        em.find(TableSession.class, f.session().getId())
                                .setStatus(TableSession.Status.OPEN));

        call(HttpMethod.POST, path(f), cashierToken, null).andExpect(status().isOk());
        assertThat(bill(f).getStatus()).isEqualTo(Bill.Status.PAID);
    }

    @Test
    void needsAnOpenShift() throws Exception {
        Fixture f = zeroFixture();

        call(HttpMethod.POST, path(f), cashierToken, null).andExpect(status().isConflict());
        assertThat(bill(f).getStatus()).isEqualTo(Bill.Status.OPEN);
    }
}
