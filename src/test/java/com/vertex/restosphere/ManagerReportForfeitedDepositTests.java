package com.vertex.restosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.service.ManagerReportService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ManagerReportForfeitedDepositTests {
    private static final LocalDate DAY = LocalDate.of(2031, 3, 14);

    @Autowired WorkspaceStore db;
    @Autowired ManagerReportService reports;

    @Test
    void summaryShowsOnlyDepositsOfCancelledOrNoShowReservations() {
        var area = new Area();
        area.setName("Report " + UUID.randomUUID());
        db.save(area);
        deposit(area, Reservation.Status.CANCELLED, "500000", DAY);
        deposit(area, Reservation.Status.COMPLETED, "300000", DAY);
        deposit(area, Reservation.Status.NO_SHOW, "700000", DAY.plusDays(1));

        var summary = reports.report(manager().getId(), DAY, DAY, null, null).summary();

        assertEquals(new BigDecimal("500000"), summary.forfeitedDeposits());
        assertEquals(1, summary.forfeitedDepositCount());
    }

    @Test
    void averageBillIgnoresPartialPaymentsOnBillsThatAreNotPaid() {
        var day = LocalDate.of(2031, 4, 10);
        payment(bill(Bill.Status.PAID), "100000", day);
        payment(bill(Bill.Status.PAID), "300000", day);
        payment(bill(Bill.Status.OPEN), "40000", day);

        var summary = reports.report(manager().getId(), day, day, null, null).summary();

        assertEquals(new BigDecimal("440000"), summary.revenue());
        assertEquals(2, summary.bills());
        assertEquals(new BigDecimal("200000"), summary.averageBill());
    }

    private Bill bill(Bill.Status status) {
        var b = new Bill();
        b.setCode("B-" + UUID.randomUUID().toString().substring(0, 8));
        b.setStatus(status);
        return db.save(b);
    }

    private void payment(Bill bill, String amount, LocalDate day) {
        var p = new Payment();
        p.setBill(bill);
        p.setAmount(new BigDecimal(amount));
        p.setMethod(Payment.Method.PAYOS);
        p.setStatus(Payment.Status.COMPLETED);
        p.setPaidAt(day.atTime(12, 0).atZone(ZoneId.of(db.lock().getTimezone())).toInstant());
        db.save(p);
    }

    private void deposit(Area area, Reservation.Status status, String amount, LocalDate day) {
        var startsAt = day.atTime(19, 0).atZone(ZoneId.of(db.lock().getTimezone())).toInstant();
        var r = new Reservation();
        r.setCode("RS-" + UUID.randomUUID().toString().substring(0, 8));
        r.setCustomerName("Cọc");
        r.setPhone("0900000000");
        r.setArea(area);
        r.setGuestCount(2);
        r.setStartsAt(startsAt);
        r.setEndsAt(startsAt.plusSeconds(3600));
        r.setSource(Reservation.Source.WEB);
        r.setStatus(status);
        db.save(r);
        var p = new Payment();
        p.setReservation(r);
        p.setAmount(new BigDecimal(amount));
        p.setMethod(Payment.Method.PAYOS);
        p.setStatus(Payment.Status.COMPLETED);
        p.setPaidAt(Instant.now());
        db.save(p);
    }

    private Employee manager() {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName("Manager");
        u.setPasswordHash("unused");
        u.setRole(Role.MANAGER);
        return db.save(u);
    }
}
