package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.TableSession;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class CashierDepositBillApiIntegrationTests extends CashierApiTestBase {
    @Override
    String prefix() {
        return "db";
    }

    @AfterEach
    void detachReservations() {
        tx.executeWithoutResult(
                s ->
                        em.createQuery("update TableSession s set s.reservation = null")
                                .executeUpdate());
    }

    private Fixture withDeposit(String amount, boolean attached) {
        Fixture f = billFixture();
        Reservation r = new Reservation();
        r.setCode("RS-" + UUID.randomUUID().toString().substring(0, 8));
        r.setCustomerName("Coc");
        r.setPhone("0900000000");
        r.setArea(f.area());
        r.setGuestCount(2);
        r.setStartsAt(Instant.now());
        r.setEndsAt(Instant.now().plusSeconds(3600));
        r.setSource(Reservation.Source.WEB);
        Reservation saved = persist(r);
        Payment deposit = new Payment();
        deposit.setReservation(saved);
        if (attached) {
            deposit.setBill(f.bill());
        }
        deposit.setAmount(new BigDecimal(amount));
        deposit.setMethod(Payment.Method.PAYOS);
        deposit.setStatus(Payment.Status.COMPLETED);
        deposit.setPaidAt(Instant.now());
        persist(deposit);
        tx.executeWithoutResult(
                s -> em.find(TableSession.class, f.session().getId()).setReservation(saved));
        return f;
    }

    private long version(Fixture f) {
        return tx.execute(s -> em.find(Bill.class, f.bill().getId()).getVersion());
    }

    private String bill(Fixture f) throws Exception {
        return ok(call(HttpMethod.GET, "/bills/" + f.bill().getId(), cashierToken, null));
    }

    private org.springframework.test.web.servlet.ResultActions cash(
            Fixture f, long amount, String key) throws Exception {
        return call(
                HttpMethod.POST,
                "/bills/" + f.bill().getId() + "/payments/cash",
                cashierToken,
                "{\"billVersion\":%d,\"amount\":%d,\"tendered\":%d,\"idempotencyKey\":\"%s\"}"
                        .formatted(version(f), amount, amount, key));
    }

    private Bill.Status billStatus(Fixture f) {
        return tx.execute(s -> em.find(Bill.class, f.bill().getId()).getStatus());
    }

    @Test
    void billResponseShowsTheDepositAndWhatIsStillDue() throws Exception {
        Fixture f = withDeposit("30000", false);

        String body = bill(f);

        assertThat(this.<Number>json(body, "$.deposit").longValue()).isEqualTo(30000L);
        assertThat(this.<Number>json(body, "$.outstanding").longValue()).isEqualTo(70000L);
        assertThat(this.<Number>json(body, "$.paid").longValue()).isEqualTo(30000L);
        assertThat(this.<Number>json(body, "$.remaining").longValue()).isEqualTo(70000L);
        assertThat(this.<Number>json(body, "$.totals.total").longValue()).isEqualTo(100000L);
    }

    @Test
    void aDepositAttachedToTheBillIsNotCountedTwice() throws Exception {
        Fixture f = withDeposit("30000", true);

        String body = bill(f);

        assertThat(this.<Number>json(body, "$.deposit").longValue()).isEqualTo(30000L);
        assertThat(this.<Number>json(body, "$.paid").longValue()).isEqualTo(30000L);
        assertThat(this.<Number>json(body, "$.outstanding").longValue()).isEqualTo(70000L);
    }

    @Test
    void billsWithoutADepositReportZero() throws Exception {
        Fixture f = billFixture();

        String body = bill(f);

        assertThat(this.<Number>json(body, "$.deposit").longValue()).isZero();
        assertThat(this.<Number>json(body, "$.outstanding").longValue()).isEqualTo(100000L);
    }

    @Test
    void cashPaymentIsCappedAtTheOutstandingAndSettlesTheBill() throws Exception {
        Fixture f = withDeposit("30000", false);
        openShift(cashierToken, 0);

        cash(f, 100000, "db-over").andExpect(status().isBadRequest());
        cash(f, 70001, "db-over2").andExpect(status().isBadRequest());
        created(cash(f, 70000, "db-exact"));

        assertThat(billStatus(f)).isEqualTo(Bill.Status.PAID);
        String body = bill(f);
        assertThat(this.<Number>json(body, "$.outstanding").longValue()).isZero();
        assertThat(this.<Number>json(body, "$.paid").longValue()).isEqualTo(100000L);
    }

    @Test
    void partialCashPaymentLeavesTheRestAfterTheDeposit() throws Exception {
        Fixture f = withDeposit("30000", false);
        openShift(cashierToken, 0);

        created(cash(f, 20000, "db-part"));

        assertThat(billStatus(f)).isEqualTo(Bill.Status.OPEN);
        assertThat(this.<Number>json(bill(f), "$.outstanding").longValue()).isEqualTo(50000L);
    }

    @Test
    void payosLinkIsCreatedForTheAmountStillMissing() throws Exception {
        Fixture f = withDeposit("30000", false);
        openShift(cashierToken, 0);

        String body =
                created(
                        call(
                                HttpMethod.POST,
                                "/bills/" + f.bill().getId() + "/payos-link",
                                cashierToken,
                                "{\"billVersion\":%d}".formatted(version(f))));

        assertThat(this.<Number>json(body, "$.amount").longValue()).isEqualTo(70000L);
    }

    @Test
    void aDepositBiggerThanTheTotalAllowsCloseZeroAndRefundsNothing() throws Exception {
        Fixture f = withDeposit("150000", false);
        openShift(cashierToken, 0);

        String before = bill(f);
        assertThat(this.<Number>json(before, "$.outstanding").longValue()).isZero();
        assertThat(this.<Number>json(before, "$.deposit").longValue()).isEqualTo(150000L);
        cash(f, 1000, "db-none").andExpect(status().isBadRequest());
        ok(call(HttpMethod.POST, "/bills/" + f.bill().getId() + "/close-zero", cashierToken, null));

        assertThat(billStatus(f)).isEqualTo(Bill.Status.PAID);
        assertThat(
                        count(
                                "select count(p) from Payment p where p.bill.id = :p0 and p.method"
                                        + " <> com.vertex.restosphere.entity.Payment.Method.PAYOS",
                                f.bill().getId()))
                .isZero();
    }

    @Test
    void closeZeroStillRefusesWhileMoneyIsDue() throws Exception {
        Fixture f = withDeposit("30000", false);
        openShift(cashierToken, 0);

        call(HttpMethod.POST, "/bills/" + f.bill().getId() + "/close-zero", cashierToken, null)
                .andExpect(status().isConflict());

        assertThat(billStatus(f)).isEqualTo(Bill.Status.OPEN);
    }

    @Test
    void theReceiptShowsTheDeposit() throws Exception {
        Fixture f = withDeposit("30000", false);

        String body =
                ok(
                        call(
                                HttpMethod.GET,
                                "/bills/" + f.bill().getId() + "/receipt",
                                cashierToken,
                                null));

        assertThat(this.<Number>json(body, "$.deposit").longValue()).isEqualTo(30000L);
        assertThat(this.<Number>json(body, "$.paid").longValue()).isEqualTo(30000L);
        assertThat(this.<Number>json(body, "$.remaining").longValue()).isEqualTo(70000L);
    }
}
