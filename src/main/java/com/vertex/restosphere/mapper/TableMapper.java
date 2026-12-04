package com.vertex.restosphere.mapper;

import static com.vertex.restosphere.common.util.Values.id;
import static com.vertex.restosphere.common.util.Values.map;

import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.ReservationTable;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Khu vực, bàn, phiên phục vụ và phân bàn dạng JSON cho các workspace. */
@Component
public class TableMapper {

    public Map<String, Object> toMap(Area a) {
        return map(
                "id",
                id(a),
                "name",
                a.getName(),
                "active",
                a.isActive(),
                "sortOrder",
                a.getSortOrder());
    }

    public Map<String, Object> toMap(RestaurantTable t, TableSession openSession) {
        return map(
                "id",
                id(t),
                "code",
                t.getCode(),
                "areaId",
                id(t.getArea()),
                "area",
                t.getArea().getName(),
                "capacity",
                t.getCapacity(),
                "seats",
                t.getCapacity(),
                "status",
                t.getStatus(),
                "sessionId",
                openSession == null ? null : id(openSession));
    }

    /**
     * Bàn cho Phục vụ: {@code upcoming} là đơn đặt đã xác nhận sắp tới; {@code blockCode} và {@code
     * blockReason} chỉ có khi bàn không mở được.
     */
    public Map<String, Object> toWaiterMap(
            RestaurantTable t,
            TableSession openSession,
            Reservation upcoming,
            String blockCode,
            String blockReason) {
        var result = toMap(t, openSession);
        result.put(
                "reservation",
                upcoming == null
                        ? null
                        : map(
                                "id",
                                id(upcoming),
                                "code",
                                upcoming.getCode(),
                                "startsAt",
                                upcoming.getStartsAt(),
                                "endsAt",
                                upcoming.getEndsAt(),
                                "guests",
                                upcoming.getGuestCount(),
                                "status",
                                upcoming.getStatus()));
        result.put("openable", blockCode == null);
        result.put("blockCode", blockCode);
        result.put("blockReason", blockReason);
        return result;
    }

    /** Kết quả mở bàn: hóa đơn chung và một phiên cho mỗi bàn. */
    public Map<String, Object> toOpenedMap(Bill bill) {
        return map(
                "billId",
                id(bill),
                "billCode",
                bill.getCode(),
                "sessions",
                bill.getSessions().stream()
                        .map(
                                s ->
                                        map(
                                                "id",
                                                id(s),
                                                "tableId",
                                                id(s.getTable()),
                                                "guests",
                                                s.getGuestCount()))
                        .toList());
    }

    public Map<String, Object> toMap(TableSession t) {
        return map(
                "id",
                id(t),
                "tableId",
                id(t.getTable()),
                "reservationId",
                id(t.getReservation()),
                "billId",
                id(t.getBill()),
                "waiterId",
                id(t.getWaiter()),
                "guestName",
                t.getGuestName(),
                "guests",
                t.getGuestCount(),
                "startedAt",
                t.getStartedAt(),
                "openedAt",
                t.getStartedAt(),
                "acceptedAt",
                t.getAcceptedAt(),
                "guestLeftAt",
                t.getGuestLeftAt(),
                "closedAt",
                t.getEndedAt(),
                "paymentRequested",
                t.getStatus() == TableSession.Status.PAYMENT_REQUESTED);
    }

    /** {@code releasedAt} chỉ có khi lịch đặt đã hết hiệu lực. */
    public Map<String, Object> toMap(ReservationTable a, boolean reservationActive) {
        return map(
                "id",
                id(a),
                "reservationId",
                id(a.getReservation()),
                "tableId",
                id(a.getTable()),
                "assignedAt",
                a.getCreatedAt(),
                "releasedAt",
                reservationActive ? null : a.getReservation().getUpdatedAt());
    }
}
