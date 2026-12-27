package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.ReservationTable;
import com.vertex.restosphere.entity.RestaurantSettings;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.mapper.TableMapper;
import com.vertex.restosphere.service.WaiterTableService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WaiterTableServiceImpl implements WaiterTableService {

    static final int LIST_HORIZON_HOURS = 24;
    private static final List<Reservation.Status> HOLDING =
            List.of(
                    Reservation.Status.PENDING,
                    Reservation.Status.CONFIRMED,
                    Reservation.Status.ARRIVED);

    private final WorkspaceStore db;
    private final TableMapper mapper;
    private final TableOpener opener;

    private record Block(HttpStatus status, String code, String message) {}

    /** Một lần đọc trạng thái dùng chung cho mọi bàn: phiên đang mở và đơn đặt sắp tới. */
    private record Snapshot(
            Set<UUID> inUse,
            Map<UUID, Reservation> nextReservation,
            Instant reservedBefore,
            ZoneId zone) {}

    @Override
    @Transactional
    public List<Map<String, Object>> list(Employee waiter) {
        var snapshot = snapshot(db.lock());
        return db
                .query(RestaurantTable.class, "from RestaurantTable t order by t.area.name, t.code")
                .stream()
                .map(
                        t -> {
                            var block = block(waiter, t, snapshot);
                            return mapper.toWaiterMap(
                                    t,
                                    null,
                                    snapshot.nextReservation().get(t.getId()),
                                    block == null ? null : block.code(),
                                    block == null ? null : block.message());
                        })
                .toList();
    }

    @Override
    @Transactional
    public Bill open(Employee waiter, List<UUID> tableIds, int guests, String guestName) {
        var settings = db.lock();
        if (new HashSet<>(tableIds).size() != tableIds.size())
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Mỗi bàn chỉ được chọn một lần.",
                    "tableIds",
                    "DUPLICATE_TABLE");
        var tables =
                tableIds.stream().map(id -> db.get(RestaurantTable.class, id.toString())).toList();
        var snapshot = snapshot(settings);
        for (var table : tables) {
            var block = block(waiter, table, snapshot);
            if (block != null)
                throw new ApiException(block.status(), block.message(), "tableIds", block.code());
        }
        requireSeats(tables, guests);
        String name = guestName == null || guestName.isBlank() ? null : guestName.strip();
        return opener.open(tables, guests, null, waiter, name);
    }

    private static void requireSeats(List<RestaurantTable> tables, int guests) {
        int capacity = tables.stream().mapToInt(RestaurantTable::getCapacity).sum();
        if (guests > capacity)
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Số khách (%d) vượt tổng sức chứa các bàn đã chọn (%d)."
                            .formatted(guests, capacity),
                    "guests",
                    "INSUFFICIENT_CAPACITY");
        if (guests < tables.size())
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Số khách không được ít hơn số bàn đã chọn.",
                    "guests",
                    "GUESTS_BELOW_TABLES");
    }

    private Snapshot snapshot(RestaurantSettings settings) {
        var now = Instant.now();
        // A table stays blocked from "now" until one sitting plus the gap between two bookings.
        var reservedBefore =
                now.plus(
                        Duration.ofMinutes(
                                ReservationWorkflowImpl.SITTING_MINUTES
                                        + settings.getBufferMinutes()));
        Set<UUID> inUse =
                new HashSet<>(
                        db.query(
                                UUID.class,
                                "select s.table.id from TableSession s where s.status<>?1",
                                TableSession.Status.CLOSED));
        Map<UUID, Reservation> next = new HashMap<>();
        for (var a :
                db.query(
                        ReservationTable.class,
                        "select a from ReservationTable a join fetch a.reservation r where"
                                + " r.status in ?1 and r.endsAt>?2 and r.startsAt<?3 order by"
                                + " r.startsAt",
                        HOLDING,
                        now,
                        now.plus(Duration.ofHours(LIST_HORIZON_HOURS))))
            next.putIfAbsent(a.getTable().getId(), a.getReservation());
        return new Snapshot(inUse, next, reservedBefore, ZoneId.of(settings.getTimezone()));
    }

    // Order matters: area first (403), then the table's own state, then upcoming bookings.
    private Block block(Employee waiter, RestaurantTable table, Snapshot s) {
        String code = table.getCode();
        var area = waiter.getAssignedArea();
        if (area != null && !area.getId().equals(table.getArea().getId()))
            return new Block(
                    HttpStatus.FORBIDDEN,
                    "OTHER_AREA",
                    "Bàn " + code + " thuộc khu khác, không nằm trong khu bạn phụ trách.");
        if (table.getStatus() == TableStatus.OUT_OF_SERVICE)
            return new Block(
                    HttpStatus.CONFLICT,
                    "TABLE_OUT_OF_SERVICE",
                    "Bàn " + code + " đang tạm ngưng phục vụ.");
        if (table.getStatus() != TableStatus.AVAILABLE || s.inUse().contains(table.getId()))
            return new Block(
                    HttpStatus.CONFLICT,
                    "TABLE_IN_USE",
                    "Bàn " + code + " đang có khách, đang dọn hoặc vừa được người khác mở.");
        var booking = s.nextReservation().get(table.getId());
        if (booking != null && booking.getStartsAt().isBefore(s.reservedBefore()))
            return new Block(
                    HttpStatus.CONFLICT,
                    "TABLE_RESERVED",
                    "Bàn %s đã được đặt lúc %s (mã %s), chưa thể mở cho khách vãng lai."
                            .formatted(
                                    code,
                                    booking.getStartsAt()
                                            .atZone(s.zone())
                                            .format(DateTimeFormatter.ofPattern("HH:mm dd/MM")),
                                    booking.getCode()));
        return null;
    }
}
