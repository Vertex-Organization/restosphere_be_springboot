package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.dto.request.TableRequest;
import com.vertex.restosphere.dto.response.ManagerTableResponse;
import com.vertex.restosphere.dto.response.TablePlan;
import com.vertex.restosphere.dto.response.TableResponse;
import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.entity.AuditLog;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.AreaRepository;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.ReservationTableRepository;
import com.vertex.restosphere.repository.RestaurantTableRepository;
import com.vertex.restosphere.repository.TableSessionRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.TableService;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class TableServiceImpl implements TableService {

    // Lich con giu ban (cung danh sach voi quy tac cu).
    private static final Set<Reservation.Status> ACTIVE_RESERVATION =
            EnumSet.of(
                    Reservation.Status.PENDING,
                    Reservation.Status.CONFIRMED,
                    Reservation.Status.ARRIVED,
                    Reservation.Status.SEATED);

    private final RestaurantTableRepository tables;
    private final AreaRepository areas;
    private final TableSessionRepository sessions;
    private final ReservationTableRepository reservationTables;
    private final RestaurantLock restaurantLock;
    private final CurrentUserService currentUser;
    private final AuditLogRepository auditLogs;

    /** Tables per area: zones 1 and 2 hold 6, zone 3 holds 12 (24 in all). */
    public static int capacity(Area area) {
        return area.getFloorZone() != null && area.getFloorZone() == 3 ? 12 : 6;
    }

    // Khoa chung voi lenh workspace, roi hoi DB bang 2 cau exists thay vi tai het phien/lich dat.
    private void requireIdle(UUID id) {
        restaurantLock.acquire();
        if (sessions.existsByTableIdAndStatusNot(id, TableSession.Status.CLOSED)
                || reservationTables.existsByTableIdAndReservationStatusIn(
                        id, ACTIVE_RESERVATION)) {
            throw ApiException.conflict(
                    "Table has an active session or reservation; use workspace commands");
        }
    }

    @Transactional(readOnly = true)
    @Override
    public List<ManagerTableResponse> listForManager(UUID actorId) {
        currentUser.require(actorId, Role.MANAGER);
        Map<UUID, UUID> sessionByTable = new HashMap<>();
        sessions.findOpenSessionIdsByTable()
                .forEach(r -> sessionByTable.putIfAbsent((UUID) r[0], (UUID) r[1]));
        Set<UUID> reserved =
                reservationTables.findTableIdsByReservationStatusIn(ACTIVE_RESERVATION);
        return tables.findAllByOrderByAreaNameAscCodeAsc().stream()
                .map(
                        t ->
                                new ManagerTableResponse(
                                        t.getId(),
                                        t.getCode(),
                                        t.getArea().getId(),
                                        t.getArea().getName(),
                                        t.getCapacity(),
                                        t.getStatus(),
                                        sessionByTable.get(t.getId()),
                                        reserved.contains(t.getId()),
                                        t.getFloorSlot(),
                                        TablePlan.of(t)))
                .toList();
    }

    @Transactional(readOnly = true)
    @Override
    public List<TableResponse> list(UUID areaId, TableStatus status) {
        List<RestaurantTable> result =
                areaId != null && status != null
                        ? tables.findByAreaIdAndStatus(areaId, status)
                        : areaId != null
                                ? tables.findByAreaId(areaId)
                                : status != null ? tables.findByStatus(status) : tables.findAll();
        return result.stream().map(TableResponse::from).toList();
    }

    @Transactional(readOnly = true)
    @Override
    public TableResponse get(UUID id) {
        return TableResponse.from(find(id));
    }

    @Override
    public TableResponse create(TableRequest req) {
        restaurantLock.acquire();
        String code = req.code().trim();
        if (tables.existsByCode(code)) {
            throw ApiException.conflict("Table code already exists");
        }
        RestaurantTable table = new RestaurantTable();
        apply(table, code, req);
        return TableResponse.from(tables.save(table));
    }

    @Override
    public TableResponse update(UUID actorId, UUID id, TableRequest req) {
        requireIdle(id);
        Employee actor = currentUser.require(actorId, Role.MANAGER);
        RestaurantTable table = find(id);
        // Chi chan o day (khong dua vao requireIdle) de PATCH /status va DELETE giu hanh vi cu.
        if (table.getStatus() == TableStatus.OCCUPIED
                || table.getStatus() == TableStatus.CLEANING) {
            throw ApiException.conflict("Table is in service or being cleaned");
        }
        String code = req.code().trim();
        if (!code.equals(table.getCode()) && tables.existsByCode(code)) {
            throw ApiException.conflict("Table code already exists");
        }
        Area area = areas.findById(req.areaId()).orElseThrow(() -> ApiException.notFound("Area"));
        TableStatus status =
                req.outOfService() == null
                        ? table.getStatus()
                        : req.outOfService() ? TableStatus.OUT_OF_SERVICE : TableStatus.AVAILABLE;
        if (code.equals(table.getCode())
                && area.getId().equals(table.getArea().getId())
                && req.capacity() == table.getCapacity()
                && status == table.getStatus()) {
            return TableResponse.from(table);
        }
        if (!area.getId().equals(table.getArea().getId())) {
            table.setFloorSlot(firstFreeSlot(area));
            clearPlan(table); // the editor places it again inside the new area
        }
        table.setCode(code);
        table.setArea(area);
        table.setCapacity(req.capacity());
        table.setStatus(status);
        AuditLog log = new AuditLog();
        log.setActor(actor);
        log.setAction("TABLE_UPDATED");
        log.setTargetType("TABLE");
        log.setTargetId(id);
        log.setDescription(
                "Cập nhật bố trí bàn "
                        + code
                        + " · "
                        + req.capacity()
                        + " ghế · "
                        + area.getName()
                        + (status == TableStatus.OUT_OF_SERVICE ? " · tạm ngưng" : ""));
        auditLogs.save(log);
        return TableResponse.from(table);
    }

    @Override
    public TableResponse updateStatus(UUID id, TableStatus status) {
        requireIdle(id);
        if (status == TableStatus.OCCUPIED) {
            throw ApiException.conflict(
                    "Table becomes occupied only through reservation check-in or a waiter opening it");
        }
        RestaurantTable table = find(id);
        table.setStatus(status);
        return TableResponse.from(table);
    }

    @Override
    public void delete(UUID id) {
        requireIdle(id);
        tables.delete(find(id));
    }

    private void apply(RestaurantTable table, String code, TableRequest req) {
        table.setCode(code);
        table.setCapacity(req.capacity());
        Area area = areas.findById(req.areaId()).orElseThrow(() -> ApiException.notFound("Area"));
        table.setArea(area);
        table.setFloorSlot(firstFreeSlot(area));
    }

    private int slotLimit(Area area) {
        return capacity(area);
    }

    /** First free slot of a full-capacity check; throws when the area already has its tables. */
    private Integer firstFreeSlot(Area area) {
        List<RestaurantTable> existing = tables.findByAreaId(area.getId());
        int limit = slotLimit(area);
        if (existing.size() >= limit)
            throw ApiException.conflict("Khu " + area.getName() + " đã đủ " + limit + " bàn.");
        return java.util.stream.IntStream.range(0, limit)
                .filter(
                        slot ->
                                existing.stream()
                                        .noneMatch(
                                                t ->
                                                        Integer.valueOf(slot)
                                                                .equals(t.getFloorSlot())))
                .boxed()
                .findFirst()
                .orElse(null);
    }

    @Override
    public TableResponse move(
            UUID actorId, UUID id, com.vertex.restosphere.dto.request.TablePositionRequest req) {
        restaurantLock.acquire();
        currentUser.require(actorId, Role.MANAGER);
        RestaurantTable table = find(id);
        Area area = areas.findById(req.areaId()).orElseThrow(() -> ApiException.notFound("Area"));
        if (req.floorSlot() < 0 || req.floorSlot() >= slotLimit(area)) {
            throw ApiException.conflict("Position is outside the physical zone");
        }
        List<RestaurantTable> destination = tables.findByAreaId(area.getId());
        RestaurantTable occupant =
                destination.stream()
                        .filter(
                                t ->
                                        !t.getId().equals(id)
                                                && req.floorSlot().equals(t.getFloorSlot()))
                        .findFirst()
                        .orElse(null);
        if (occupant != null) {
            if (table.getFloorSlot() == null)
                throw ApiException.conflict("Source table has no position");
            occupant.setArea(table.getArea());
            occupant.setFloorSlot(table.getFloorSlot());
        } else if (!area.getId().equals(table.getArea().getId())
                && destination.size() >= slotLimit(area)) {
            throw ApiException.conflict("Physical zone is full");
        }
        table.setArea(area);
        table.setFloorSlot(req.floorSlot());
        clearPlan(table);
        return TableResponse.from(table);
    }

    private static void clearPlan(RestaurantTable table) {
        table.setPlanX(null);
        table.setPlanY(null);
    }

    private RestaurantTable find(UUID id) {
        return tables.findById(id).orElseThrow(() -> ApiException.notFound("Table"));
    }
}
