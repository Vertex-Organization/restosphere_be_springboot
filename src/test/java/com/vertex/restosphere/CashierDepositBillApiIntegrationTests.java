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

    private org.springframework.test.web.servlet.ResultActions closeZero(Fixture f, String body)
            throws Exception {
        return call(HttpMethod.POST, "/bills/" + f.bill().getId() + "/close-zero", cashierToken, body);
    }

    @Test
    void aDepositBiggerThanTheTotalAllowsCloseZeroOnceTheCashierChoosesWhatToDoWithTheSurplus()
            throws Exception {
        Fixture f = withDeposit("150000", false);
        openShift(cashierToken, 0);

        String before = bill(f);
        assertThat(this.<Number>json(before, "$.outstanding").longValue()).isZero();
        assertThat(this.<Number>json(before, "$.deposit").longValue()).isEqualTo(150000L);
        cash(f, 1000, "db-none").andExpect(status().isBadRequest());
        ok(closeZero(f, "{\"surplus\":\"REFUND_CASH\"}"));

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

    @Test
    void aSurplusDepositIsShownAsMoneyToRefundOnTheBillAndTheReceipt() throws Exception {
        Fixture f = withDeposit("150000", false);

        String bill = bill(f);
        String receipt =
                ok(
                        call(
                                HttpMethod.GET,
                                "/bills/" + f.bill().getId() + "/receipt",
                                cashierToken,
                                null));

        assertThat(this.<Number>json(bill, "$.depositRefund").longValue()).isEqualTo(50000L);
        assertThat(this.<Number>json(receipt, "$.depositRefund").longValue()).isEqualTo(50000L);
    }

    @Test
    void noSurplusMeansNoRefundLine() throws Exception {
        Fixture f = withDeposit("100000", false);
        Fixture g = withDeposit("30000", false);

        assertThat(this.<Number>json(bill(f), "$.depositRefund").longValue()).isZero();
        assertThat(this.<Number>json(bill(g), "$.depositRefund").longValue()).isZero();
    }

    @Test
    void aSurplusDepositCannotBeLeftHangingTheCashierMustChoose() throws Exception {
        Fixture f = withDeposit("150000", false);
        openShift(cashierToken, 0);

        for (String body : new String[] {null, "{}", "{\"surplus\":\"\"}"}) {
            String error = closeZero(f, body).andExpect(status().isBadRequest()).andReturn()
                    .getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            assertThat(error).contains("phần cọc dư");
        }
        closeZero(f, "{\"surplus\":\"KEEP_IT\"}").andExpect(status().isBadRequest());

        assertThat(billStatus(f)).isEqualTo(Bill.Status.OPEN);
        assertThat(refundNotices(f)).isZero();
    }

    @Test
    void theChoiceIsRecordedOnTheBillAndShownOnTheResponse() throws Exception {
        Fixture refunded = withDeposit("150000", false);
        Fixture voluntary = withDeposit("120000", false);
        openShift(cashierToken, 0);

        String a = ok(closeZero(refunded, "{\"surplus\":\"REFUND_CASH\"}"));
        String b = ok(closeZero(voluntary, "{\"surplus\":\"VOLUNTARY\"}"));

        assertThat(this.<String>json(a, "$.depositSurplusMethod")).isEqualTo("REFUND_CASH");
        assertThat(this.<Number>json(a, "$.depositRefund").longValue()).isEqualTo(50000L);
        assertThat(this.<String>json(b, "$.depositSurplusMethod")).isEqualTo("VOLUNTARY");
        assertThat(this.<Number>json(b, "$.depositRefund").longValue()).isEqualTo(20000L);
    }

    @Test
    void aBillWithNoSurplusClosesWithoutAnyChoiceAndIgnoresOne() throws Exception {
        Fixture exact = withDeposit("100000", false);
        openShift(cashierToken, 0);

        String body = ok(closeZero(exact, "{\"surplus\":\"VOLUNTARY\"}"));

        assertThat(billStatus(exact)).isEqualTo(Bill.Status.PAID);
        assertThat(body).doesNotContain("depositSurplusMethod");
    }

    @Test
    void aCashRefundComesOutOfTheDrawerSoTheShiftStillBalances() throws Exception {
        Fixture f = withDeposit("150000", false);
        String shiftId = openShift(cashierToken, 200000);

        ok(closeZero(f, "{\"surplus\":\"REFUND_CASH\"}"));
        String closed =
                ok(
                        call(
                                HttpMethod.POST,
                                "/shifts/" + shiftId + "/close",
                                cashierToken,
                                "{\"countedCash\":150000}"));

        assertThat(this.<Number>json(closed, "$.expectedCash").longValue()).isEqualTo(150000L);
    }

    @Test
    void aVoluntarySurplusLeavesTheDrawerAlone() throws Exception {
        Fixture f = withDeposit("150000", false);
        String shiftId = openShift(cashierToken, 200000);

        ok(closeZero(f, "{\"surplus\":\"VOLUNTARY\"}"));
        String closed =
                ok(
                        call(
                                HttpMethod.POST,
                                "/shifts/" + shiftId + "/close",
                                cashierToken,
                                "{\"countedCash\":200000}"));

        assertThat(this.<Number>json(closed, "$.expectedCash").longValue()).isEqualTo(200000L);
    }

    @Test
    void closingABillWithASurplusDepositTellsTheManagerOnce() throws Exception {
        Fixture f = withDeposit("150000", false);
        openShift(cashierToken, 0);

        ok(closeZero(f, "{\"surplus\":\"REFUND_CASH\"}"));

        assertThat(refundNotices(f)).isEqualTo(1);
        String body =
                tx.execute(
                        s ->
                                em.createQuery(
                                                "select n.body from Notification n where"
                                                        + " n.kind = 'DEPOSIT_REFUND_DUE' and"
                                                        + " n.path = :p",
                                                String.class)
                                        .setParameter("p", f.bill().getId().toString())
                                        .getSingleResult());
        assertThat(body).contains("50.000");
    }

    private long refundNotices(Fixture f) {
        return count(
                "select count(n) from Notification n where n.kind = 'DEPOSIT_REFUND_DUE' and"
                        + " n.audienceRole = com.vertex.restosphere.common.enums.Role.MANAGER and"
                        + " n.path = :p0",
                f.bill().getId().toString());
    }
}
