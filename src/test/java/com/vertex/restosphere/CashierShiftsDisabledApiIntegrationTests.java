package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.TableSession;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;

/** Cashier shifts turned off: the cashier works without opening a shift. */
@TestPropertySource(properties = "app.cashier.shifts-enabled=false")
class CashierShiftsDisabledApiIntegrationTests extends CashierApiTestBase {
    @Override
    String prefix() {
        return "nsh";
    }

    @AfterEach
    void detachReservations() {
        tx.executeWithoutResult(
                s ->
                        em.createQuery("update TableSession s set s.reservation = null")
                                .executeUpdate());
    }

    private long version(Fixture f) {
        return tx.execute(s -> em.find(Bill.class, f.bill().getId()).getVersion());
    }

    private Bill reloadBill(Fixture f) {
        return tx.execute(
                s -> {
                    Bill b = em.find(Bill.class, f.bill().getId());
                    if (b.getDepositSurplusShift() != null) b.getDepositSurplusShift().getId();
                    return b;
                });
    }

    private String payCash(Fixture f, long amount, String key) throws Exception {
        return created(
                call(
                        HttpMethod.POST,
                        "/bills/" + f.bill().getId() + "/payments/cash",
                        cashierToken,
                        "{\"billVersion\":%d,\"amount\":%d,\"tendered\":%d,\"idempotencyKey\":\"%s\"}"
                                .formatted(version(f), amount, amount, key)));
    }

    @Test
    void configTellsTheScreenShiftsAreOffAndListsNoShift() throws Exception {
        String config = ok(call(HttpMethod.GET, "/config", cashierToken, null));
        assertThat(this.<Boolean>json(config, "$.shiftsEnabled")).isFalse();
        String shifts = ok(call(HttpMethod.GET, "/shifts", cashierToken, null));
        assertThat(this.<java.util.List<?>>json(shifts, "$")).isEmpty();
    }

    @Test
    void openingAShiftIsRefusedWhileShiftsAreOff() throws Exception {
        call(HttpMethod.POST, "/shifts/open", cashierToken, "{\"openingFloat\":0}")
                .andExpect(status().isConflict());
        assertThat(count("select count(c) from CashierShift c where c.cashier.id = :p0", cashier.getId()))
                .isZero();
    }

    @Test
    void cashPaymentNeedsNoShift() throws Exception {
        Fixture f = billFixture();
        String body = payCash(f, 100000, "nsh-cash");
        assertThat(this.<String>json(body, "$.status")).isEqualTo("SUCCEEDED");
        assertThat(this.<Object>json(body, "$.shiftId")).isNull();
        assertThat(reloadBill(f).getStatus()).isEqualTo(Bill.Status.PAID);
    }

    @Test
    void cashDepositNeedsNoShift() throws Exception {
        Reservation r = new Reservation();
        r.setCode("RS-NSH-" + UUID.randomUUID().toString().substring(0, 6));
        r.setCustomerName("Khach coc");
        r.setPhone("0909000002");
        r.setGuestCount(2);
        r.setStartsAt(Instant.now().plusSeconds(86400));
        r.setEndsAt(Instant.now().plusSeconds(86400 + 7200));
        r.setSource(Reservation.Source.WALK_IN);
        r.setDepositAmount(new BigDecimal("150000"));
        r.setDepositDueAt(Instant.now().plusSeconds(600));
        r.setDepositCashRequestedAt(Instant.now());
        Reservation saved = persist(r);

        String body =
                created(
                        call(
                                HttpMethod.POST,
                                "/reservations/" + saved.getId() + "/deposit/cash",
                                cashierToken,
                                "{\"tendered\":150000,\"idempotencyKey\":\"nsh-dep\"}"));
        assertThat(this.<String>json(body, "$.status")).isEqualTo("SUCCEEDED");
        assertThat(this.<Object>json(body, "$.shiftId")).isNull();
    }

    @Test
    void cashVoidCanBeRequestedAndApprovedWithoutAShift() throws Exception {
        Fixture f = billFixture();
        String paymentId = this.<String>json(payCash(f, 100000, "nsh-void"), "$.id");
        String requestId =
                this.<String>json(
                        created(
                                call(
                                        HttpMethod.POST,
                                        "/payments/" + paymentId + "/void-requests",
                                        cashierToken,
                                        "{\"reason\":\"thu nham so tien\"}")),
                        "$.id");
        Employee manager = saveUser("nsh-manager@restosphere.test", Role.MANAGER);
        mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                        "/api/v1/manager/approvals/" + requestId + "/decision")
                                .header(
                                        org.springframework.http.HttpHeaders.AUTHORIZATION,
                                        bearer(manager.getEmail()))
                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                .content("{\"approve\":true,\"reason\":\"Dong y huy\"}"))
                .andExpect(status().isOk());

        assertThat(reloadBill(f).getStatus()).isEqualTo(Bill.Status.OPEN);
        Payment.Status paymentStatus =
                tx.execute(s -> em.find(Payment.class, UUID.fromString(paymentId)).getStatus());
        assertThat(paymentStatus).isEqualTo(Payment.Status.VOIDED);
    }

    @Test
    void depositSurplusCanBeRefundedInCashWithoutAShift() throws Exception {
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
        deposit.setAmount(new BigDecimal("150000"));
        deposit.setMethod(Payment.Method.PAYOS);
        deposit.setStatus(Payment.Status.COMPLETED);
        deposit.setPaidAt(Instant.now());
        persist(deposit);
        tx.executeWithoutResult(
                s -> em.find(TableSession.class, f.session().getId()).setReservation(saved));

        ok(
                call(
                        HttpMethod.POST,
                        "/bills/" + f.bill().getId() + "/close-zero",
                        cashierToken,
                        "{\"surplus\":\"REFUND_CASH\"}"));

        Bill bill = reloadBill(f);
        assertThat(bill.getStatus()).isEqualTo(Bill.Status.PAID);
        assertThat(bill.getDepositSurplusMethod()).isEqualTo(Bill.SurplusMethod.REFUND_CASH);
        assertThat(bill.getDepositSurplusShift()).isNull();
    }
}
