package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Mở phiên phục vụ trên các bàn đã được kiểm tra; dùng chung cho check-in và Phục vụ mở bàn. */
@Component
@RequiredArgsConstructor
public class TableOpener {

    private final WorkspaceStore db;
    private final BillingWorkflow billing;

    /**
     * Mỗi bàn một phiên, tất cả chung MỘT hóa đơn mới; khách chia theo sức chứa, mỗi bàn ít nhất 1.
     * {@code waiter} null thì phiên chờ Phục vụ khu nhận; khác null thì người đó phụ trách ngay.
     */
    public Bill open(
            List<RestaurantTable> tables,
            int guests,
            Reservation reservation,
            Employee waiter,
            String guestName) {
        var now = Instant.now();
        var bill = billing.open();
        int remaining = guests;
        for (int i = 0; i < tables.size(); i++) {
            var table = tables.get(i);
            int seated = Math.min(table.getCapacity(), remaining - (tables.size() - i - 1));
            remaining -= seated;
            var session = new TableSession();
            session.setBill(bill);
            bill.getSessions().add(session);
            session.setTable(table);
            session.setReservation(reservation);
            session.setGuestCount(seated);
            session.setGuestName(guestName);
            session.setStartedAt(now.plusMillis(i));
            session.setWaiter(waiter);
            if (waiter != null) session.setAcceptedAt(now);
            db.save(session);
            table.setStatus(TableStatus.OCCUPIED);
        }
        return bill;
    }
}
