package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.common.enums.DiscountMode;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Customer;
import com.vertex.restosphere.entity.DiscountCode;
import com.vertex.restosphere.entity.DiscountCodeRedemption;
import com.vertex.restosphere.entity.Payment;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class CashierDiscountCodeApiIntegrationTests extends CashierApiTestBase {
    @Override
    String prefix() {
        return "dc";
    }

    private DiscountCode code(String name, DiscountMode mode, String value) {
        DiscountCode c = new DiscountCode();
        c.setCode("DC" + name + UUID.randomUUID().toString().substring(0, 6).toUpperCase());
        c.setMode(mode);
        c.setValue(new BigDecimal(value));
        c.setStartsAt(Instant.now().minus(1, ChronoUnit.DAYS));
        c.setEndsAt(Instant.now().plus(1, ChronoUnit.DAYS));
        return c;
    }

    private DiscountCode percent(String value) {
        return persist(code("P", DiscountMode.PERCENT, value));
    }

    private Customer member(String phone, boolean enabled) {
        Customer c = new Customer();
        c.setFullName("Member " + phone);
        c.setPhone(phone);
        c.setEnabled(enabled);
        return persist(c);
    }

    private static String phone() {
        return "09" + String.format("%08d", Math.floorMod(UUID.randomUUID().hashCode(), 100000000));
    }

    private String path(Fixture f) {
        return "/bills/" + f.bill().getId() + "/discount-code";
    }

    private long version(Fixture f) {
        return tx.execute(s -> em.find(Bill.class, f.bill().getId()).getVersion());
    }

    private String body(String code, String phone, Fixture f) {
        return "{\"code\":\"%s\",%s\"billVersion\":%d}"
                .formatted(code, phone == null ? "" : "\"phone\":\"" + phone + "\",", version(f));
    }

    private Bill reloadBill(Fixture f) {
        return tx.execute(
                s -> {
                    Bill b = em.find(Bill.class, f.bill().getId());
                    if (b.getDiscountCode() != null) {
                        b.getDiscountCode().getCode();
                    }
                    if (b.getDiscountCustomer() != null) {
                        b.getDiscountCustomer().getPhone();
                    }
                    return b;
                });
    }

    private DiscountCode reload(DiscountCode c) {
        return tx.execute(s -> em.find(DiscountCode.class, c.getId()));
    }

    private String conflict(Fixture f, String code, String phone) throws Exception {
        return call(HttpMethod.POST, path(f), cashierToken, body(code, phone, f))
                .andExpect(status().isConflict())
                .andReturn()
                .getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private String badRequest(Fixture f, String code, String phone) throws Exception {
        return call(HttpMethod.POST, path(f), cashierToken, body(code, phone, f))
                .andExpect(status().isBadRequest())
                .andReturn()
                .getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private void payRemaining(Fixture f, String key) throws Exception {
        String bill = ok(call(HttpMethod.GET, "/bills/" + f.bill().getId(), cashierToken, null));
        int remaining = this.<Number>json(bill, "$.remaining").intValue();
        created(
                call(
                        HttpMethod.POST,
                        "/bills/" + f.bill().getId() + "/payments/cash",
                        cashierToken,
                        "{\"billVersion\":%d,\"amount\":%d,\"tendered\":%d,\"idempotencyKey\":\"%s\"}"
                                .formatted(version(f), remaining, remaining, key)));
    }

    @Test
    void authIsEnforced() throws Exception {
        DiscountCode c = percent("10");
        Fixture f = billFixture();
        call(HttpMethod.POST, path(f), null, body(c.getCode(), null, f))
                .andExpect(status().isUnauthorized());
        call(HttpMethod.POST, path(f), waiterToken, body(c.getCode(), null, f))
                .andExpect(status().isForbidden());
    }

    @Test
    void percentCodeSetsTheDiscountAndShowsTheCode() throws Exception {
        DiscountCode c = percent("10");
        Fixture f = billFixture();

        String res =
                ok(
                        call(
                                HttpMethod.POST,
                                path(f),
                                cashierToken,
                                body(c.getCode().toLowerCase(), null, f)));

        assertThat(this.<String>json(res, "$.discount.code")).isEqualTo(c.getCode());
        assertThat(this.<String>json(res, "$.discount.mode")).isEqualTo("PERCENT");
        assertThat(this.<Number>json(res, "$.totals.discount").intValue()).isEqualTo(10000);
        Bill bill = reloadBill(f);
        assertThat(bill.getDiscountCode().getId()).isEqualTo(c.getId());
        assertThat(bill.getDiscountCustomer()).isNull();
        assertThat(reload(c).getUsedCount()).isZero();
    }

    @Test
    void amountCodeSetsTheDiscount() throws Exception {
        DiscountCode c = persist(code("A", DiscountMode.AMOUNT, "30000"));
        Fixture f = billFixture();

        String res = ok(call(HttpMethod.POST, path(f), cashierToken, body(c.getCode(), null, f)));

        assertThat(this.<Number>json(res, "$.totals.discount").intValue()).isEqualTo(30000);
    }

    @Test
    void percentCodeIsCappedByMaxDiscount() throws Exception {
        DiscountCode c = code("M", DiscountMode.PERCENT, "50");
        c.setMaxDiscount(new BigDecimal("20000"));
        c = persist(c);
        Fixture f = billFixture();

        String res = ok(call(HttpMethod.POST, path(f), cashierToken, body(c.getCode(), null, f)));

        assertThat(this.<Number>json(res, "$.totals.discount").intValue()).isEqualTo(20000);
    }

    @Test
    void unknownCodeIs400() throws Exception {
        Fixture f = billFixture();
        assertThat(badRequest(f, "NOSUCHCODE", null)).contains("Mã giảm giá không tồn tại.");
    }

    @Test
    void inactiveExpiredNotStartedAndUsedUpCodesAre409() throws Exception {
        Fixture f = billFixture();
        DiscountCode off = code("O", DiscountMode.PERCENT, "10");
        off.setActive(false);
        off = persist(off);
        assertThat(conflict(f, off.getCode(), null)).contains("Mã giảm giá đã bị tắt.");

        DiscountCode future = code("F", DiscountMode.PERCENT, "10");
        future.setStartsAt(Instant.now().plus(1, ChronoUnit.HOURS));
        future.setEndsAt(Instant.now().plus(2, ChronoUnit.HOURS));
        future = persist(future);
        assertThat(conflict(f, future.getCode(), null))
                .contains("Mã giảm giá chưa đến thời gian áp dụng.");

        DiscountCode past = code("E", DiscountMode.PERCENT, "10");
        past.setStartsAt(Instant.now().minus(2, ChronoUnit.HOURS));
        past.setEndsAt(Instant.now().minus(1, ChronoUnit.HOURS));
        past = persist(past);
        assertThat(conflict(f, past.getCode(), null)).contains("Mã giảm giá đã hết hạn.");

        DiscountCode full = code("U", DiscountMode.PERCENT, "10");
        full.setUsageLimit(2);
        full.setUsedCount(2);
        full = persist(full);
        assertThat(conflict(f, full.getCode(), null)).contains("Mã giảm giá đã hết lượt sử dụng.");

        assertThat(reloadBill(f).getDiscountCode()).isNull();
    }

    @Test
    void billBelowTheMinimumSubtotalIs409() throws Exception {
        DiscountCode c = code("S", DiscountMode.PERCENT, "10");
        c.setMinSubtotal(new BigDecimal("100001"));
        c = persist(c);
        Fixture f = billFixture();

        assertThat(conflict(f, c.getCode(), null)).contains("giá trị tối thiểu");

        DiscountCode exact = code("X", DiscountMode.PERCENT, "10");
        exact.setMinSubtotal(new BigDecimal("100000"));
        exact = persist(exact);
        ok(call(HttpMethod.POST, path(f), cashierToken, body(exact.getCode(), null, f)));
    }

    @Test
    void oneDiscountPerBill() throws Exception {
        DiscountCode first = percent("10");
        DiscountCode second = percent("20");
        Fixture f = billFixture();
        ok(call(HttpMethod.POST, path(f), cashierToken, body(first.getCode(), null, f)));

        assertThat(conflict(f, second.getCode(), null)).contains("đã áp mã giảm giá");
        assertThat(reloadBill(f).getDiscountCode().getId()).isEqualTo(first.getId());

        Fixture manual = billFixture();
        ok(
                call(
                        HttpMethod.PUT,
                        "/bills/" + manual.bill().getId() + "/discount",
                        cashierToken,
                        "{\"billVersion\":%d,\"discount\":{\"mode\":\"AMOUNT\",\"value\":1000,\"reason\":\"khach quen\"}}"
                                .formatted(version(manual))));
        assertThat(conflict(manual, second.getCode(), null)).contains("giảm giá khác");
    }

    @Test
    void aMemberCannotUseTheSameCodeOnTwoOpenBills() throws Exception {
        DiscountCode c = code("T", DiscountMode.PERCENT, "10");
        c.setMemberOnly(true);
        c = persist(c);
        String phone = phone();
        member(phone, true);
        Fixture first = billFixture();
        Fixture second = billFixture();
        ok(call(HttpMethod.POST, path(first), cashierToken, body(c.getCode(), phone, first)));

        assertThat(conflict(second, c.getCode(), phone)).contains("đang nằm trên một hóa đơn khác");
        assertThat(reloadBill(second).getDiscountCode()).isNull();

        // Releasing the first bill's discount frees the code for the second bill.
        tx.executeWithoutResult(
                s -> {
                    Bill b = em.find(Bill.class, first.bill().getId());
                    b.setDiscountCode(null);
                    b.setDiscountCustomer(null);
                    b.setDiscountMode(null);
                    b.setDiscountValue(null);
                });
        ok(call(HttpMethod.POST, path(second), cashierToken, body(c.getCode(), phone, second)));
    }

    @Test
    void afterTheFirstBillIsPaidTheMemberCannotUseTheCodeAgainButPaymentNeverFails()
            throws Exception {
        DiscountCode c = code("Z", DiscountMode.PERCENT, "10");
        c.setMemberOnly(true);
        c = persist(c);
        String phone = phone();
        member(phone, true);
        Fixture first = billFixture();
        Fixture second = billFixture();
        openShift(cashierToken, 0);
        ok(call(HttpMethod.POST, path(first), cashierToken, body(c.getCode(), phone, first)));
        conflict(second, c.getCode(), phone);

        payRemaining(first, "dc-pay-" + UUID.randomUUID());

        assertThat(reload(c).getUsedCount()).isEqualTo(1);
        assertThat(conflict(second, c.getCode(), phone)).contains("đã dùng mã giảm giá này rồi");
        payRemaining(second, "dc-pay-" + UUID.randomUUID());
    }

    @Test
    void usedPlusCodesSittingOnOpenBillsCannotExceedTheUsageLimit() throws Exception {
        DiscountCode c = code("L", DiscountMode.PERCENT, "10");
        c.setUsageLimit(2);
        c.setUsedCount(1);
        c = persist(c);
        Fixture first = billFixture();
        Fixture second = billFixture();
        ok(call(HttpMethod.POST, path(first), cashierToken, body(c.getCode(), null, first)));

        assertThat(conflict(second, c.getCode(), null)).contains("hết lượt sử dụng");
        assertThat(reloadBill(second).getDiscountCode()).isNull();
    }

    @Test
    void aCodeStaysUsableOnABillThatIsAlreadyPaidElsewhere() throws Exception {
        DiscountCode c = code("N", DiscountMode.PERCENT, "10");
        c.setUsageLimit(5);
        c = persist(c);
        Fixture paid = billFixture();
        Fixture open = billFixture();
        ok(call(HttpMethod.POST, path(paid), cashierToken, body(c.getCode(), null, paid)));
        tx.executeWithoutResult(s -> em.find(Bill.class, paid.bill().getId()).setStatus(Bill.Status.PAID));

        ok(call(HttpMethod.POST, path(open), cashierToken, body(c.getCode(), null, open)));
    }

    @Test
    void pendingPayosQrBlocksTheCode() throws Exception {
        DiscountCode c = percent("10");
        Fixture f = billFixture();
        Payment qr = new Payment();
        qr.setBill(f.bill());
        qr.setAmount(new BigDecimal("100000"));
        qr.setMethod(Payment.Method.PAYOS);
        qr.setStatus(Payment.Status.PENDING);
        persist(qr);

        assertThat(conflict(f, c.getCode(), null)).contains("mã QR payOS");
        assertThat(reloadBill(f).getDiscountCode()).isNull();
    }

    @Test
    void staleBillVersionIs409() throws Exception {
        DiscountCode c = percent("10");
        Fixture f = billFixture();
        call(
                        HttpMethod.POST,
                        path(f),
                        cashierToken,
                        "{\"code\":\"%s\",\"billVersion\":%d}"
                                .formatted(c.getCode(), version(f) + 5))
                .andExpect(status().isConflict());
    }

    @Test
    void memberOnlyCodeNeedsAnActiveMemberWhoHasNotUsedIt() throws Exception {
        DiscountCode c = code("V", DiscountMode.PERCENT, "10");
        c.setMemberOnly(true);
        c = persist(c);
        Fixture f = billFixture();
        String phone = phone();

        assertThat(badRequest(f, c.getCode(), null)).contains("số điện thoại");
        assertThat(conflict(f, c.getCode(), phone)).contains("chưa là thành viên");

        Customer disabled = member("08" + phone.substring(2), false);
        assertThat(conflict(f, c.getCode(), disabled.getPhone())).contains("chưa là thành viên");

        Customer used = member("07" + phone.substring(2), true);
        Fixture other = billFixture();
        DiscountCodeRedemption r = new DiscountCodeRedemption();
        r.setDiscountCode(c);
        r.setBill(other.bill());
        r.setCustomer(used);
        tx.executeWithoutResult(s -> em.persist(r));
        assertThat(conflict(f, c.getCode(), used.getPhone())).contains("đã dùng mã");

        Customer fresh = member("06" + phone.substring(2), true);
        ok(call(HttpMethod.POST, path(f), cashierToken, body(c.getCode(), fresh.getPhone(), f)));
        assertThat(reloadBill(f).getDiscountCustomer().getId()).isEqualTo(fresh.getId());
    }

    @Test
    void removingTheDiscountClearsTheCodeAndKeepsTheUsage() throws Exception {
        DiscountCode c = percent("10");
        Fixture f = billFixture();
        ok(call(HttpMethod.POST, path(f), cashierToken, body(c.getCode(), null, f)));

        String res =
                ok(
                        call(
                                HttpMethod.DELETE,
                                "/bills/"
                                        + f.bill().getId()
                                        + "/discount?billVersion="
                                        + version(f),
                                cashierToken,
                                null));

        assertThat(this.<Number>json(res, "$.totals.discount").intValue()).isZero();
        Bill bill = reloadBill(f);
        assertThat(bill.getDiscountCode()).isNull();
        assertThat(bill.getDiscountCustomer()).isNull();
        assertThat(reload(c).getUsedCount()).isZero();
    }

    @Test
    void paymentConsumesOneUsageAndRecordsTheRedemption() throws Exception {
        DiscountCode c = code("R", DiscountMode.PERCENT, "10");
        c.setMemberOnly(true);
        c = persist(c);
        Customer customer = member(phone(), true);
        Fixture f = billFixture();
        openShift(cashierToken, 0);
        ok(call(HttpMethod.POST, path(f), cashierToken, body(c.getCode(), customer.getPhone(), f)));
        assertThat(reload(c).getUsedCount()).isZero();

        payRemaining(f, "dc-pay-1");

        assertThat(reloadBill(f).getStatus()).isEqualTo(Bill.Status.PAID);
        assertThat(reload(c).getUsedCount()).isEqualTo(1);
        assertThat(
                        count(
                                "select count(r) from DiscountCodeRedemption r where"
                                        + " r.discountCode.id = :p0 and r.bill.id = :p1 and"
                                        + " r.customer.id = :p2",
                                c.getId(),
                                f.bill().getId(),
                                customer.getId()))
                .isEqualTo(1);
    }

    @Test
    void closingAZeroBillConsumesTheUsageToo() throws Exception {
        DiscountCode c = percent("100");
        Fixture f = billFixture();
        openShift(cashierToken, 0);
        ok(call(HttpMethod.POST, path(f), cashierToken, body(c.getCode(), null, f)));

        ok(call(HttpMethod.POST, "/bills/" + f.bill().getId() + "/close-zero", cashierToken, null));

        assertThat(reloadBill(f).getStatus()).isEqualTo(Bill.Status.PAID);
        assertThat(reload(c).getUsedCount()).isEqualTo(1);
        assertThat(
                        count(
                                "select count(r) from DiscountCodeRedemption r where"
                                        + " r.discountCode.id = :p0",
                                c.getId()))
                .isEqualTo(1);
    }

    @Test
    void aCodeWithOneUseLeftGoesToTheFirstBillAndTheSecondIsRefusedAtApplyTime() throws Exception {
        DiscountCode c = code("L", DiscountMode.PERCENT, "10");
        c.setUsageLimit(1);
        c = persist(c);
        Fixture first = billFixture();
        Fixture second = billFixture();
        openShift(cashierToken, 0);
        ok(call(HttpMethod.POST, path(first), cashierToken, body(c.getCode(), null, first)));

        assertThat(conflict(second, c.getCode(), null)).contains("hết lượt sử dụng");
        payRemaining(first, "dc-pay-a");
        payRemaining(second, "dc-pay-b");

        assertThat(reloadBill(first).getStatus()).isEqualTo(Bill.Status.PAID);
        assertThat(reloadBill(second).getStatus()).isEqualTo(Bill.Status.PAID);
        assertThat(reloadBill(second).getDiscountCode()).isNull();
        assertThat(reload(c).getUsedCount()).isEqualTo(1);
    }

    @Test
    void billsWithoutACodeDoNotTouchAnyUsage() throws Exception {
        DiscountCode c = percent("10");
        Fixture f = billFixture();
        openShift(cashierToken, 0);

        payRemaining(f, "dc-pay-none");

        assertThat(reload(c).getUsedCount()).isZero();
        assertThat(count("select count(r) from DiscountCodeRedemption r")).isZero();
    }
}
