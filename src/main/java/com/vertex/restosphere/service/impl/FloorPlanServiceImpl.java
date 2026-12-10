package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.common.util.Base64ImageDecoder;
import com.vertex.restosphere.dto.request.FloorPlanRequest;
import com.vertex.restosphere.dto.request.FloorPlanRequest.AreaLayout;
import com.vertex.restosphere.dto.request.FloorPlanRequest.NewTable;
import com.vertex.restosphere.dto.request.FloorPlanRequest.TableLayout;
import com.vertex.restosphere.dto.request.RestaurantImageRequest;
import com.vertex.restosphere.dto.response.FloorPlanResponse;
import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.entity.AuditLog;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.RestaurantSettings;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.AreaRepository;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.ReservationTableRepository;
import com.vertex.restosphere.repository.RestaurantTableRepository;
import com.vertex.restosphere.repository.TableSessionRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.FloorPlanService;
import com.vertex.restosphere.service.ImageStorageService;
import com.vertex.restosphere.service.WorkspaceStore;
import jakarta.persistence.EntityManager;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class FloorPlanServiceImpl implements FloorPlanService {

    static final Set<String> SHAPES = Set.of("RECT", "ROUND");
    static final int MAX_SEATS = 20;
    private static final double MIN_TABLE = 1, MAX_TABLE = 40, MIN_AREA = 2, EDGE = 0.5;
    private static final Set<Reservation.Status> ACTIVE_RESERVATION =
            EnumSet.of(
                    Reservation.Status.PENDING,
                    Reservation.Status.CONFIRMED,
                    Reservation.Status.ARRIVED,
                    Reservation.Status.SEATED);

    private final WorkspaceStore store;
    private final CurrentUserService currentUser;
    private final AreaRepository areas;
    private final RestaurantTableRepository tables;
    private final TableSessionRepository sessions;
    private final ReservationTableRepository reservationTables;
    private final AuditLogRepository auditLogs;
    private final ImageStorageService imageStorage;
    private final EntityManager em;

    @Transactional(readOnly = true)
    @Override
    public FloorPlanResponse get(UUID actorId) {
        currentUser.require(actorId, Role.MANAGER);
        return new FloorPlanResponse(
                store.all(RestaurantSettings.class).stream()
                        .findFirst()
                        .map(RestaurantSettings::getFloorPlanUrl)
                        .orElse(null));
    }

    @Override
    public FloorPlanResponse save(UUID actorId, FloorPlanRequest req) {
        RestaurantSettings settings = store.lock();
        Employee actor = currentUser.require(actorId, Role.MANAGER);
        List<AreaLayout> areaLayouts = orEmpty(req.areas());
        List<TableLayout> tableLayouts = orEmpty(req.tables());
        List<NewTable> created = orEmpty(req.created());
        Set<UUID> deleted = new HashSet<>(orEmpty(req.deleted()));

        Map<UUID, Area> areaById =
                areas.findAll().stream().collect(Collectors.toMap(Area::getId, a -> a));
        Map<UUID, RestaurantTable> tableById =
                tables.findAll().stream()
                        .collect(Collectors.toMap(RestaurantTable::getId, Function.identity()));
        Set<UUID> busy = busyTables(tableById);

        // Areas: region and name; names stay unique across all areas.
        Map<UUID, String> areaNames = new HashMap<>();
        areaById.values().forEach(a -> areaNames.put(a.getId(), a.getName()));
        for (AreaLayout a : areaLayouts) {
            if (!areaById.containsKey(a.id()))
                throw conflict("Khu vực không còn tồn tại, hãy tải lại mặt bằng.");
            region(a.x(), a.y(), a.w(), a.h());
            areaNames.put(a.id(), name(a.name()));
        }
        requireUnique(areaNames.values(), "Tên khu vực bị trùng: ");

        // Tables: deleted, moved or edited, and new ones.
        Map<UUID, String> codes = new HashMap<>();
        tableById.values().forEach(t -> codes.put(t.getId(), t.getCode()));
        for (UUID id : deleted) {
            RestaurantTable t = tableById.get(id);
            if (t == null) throw conflict("Bàn cần xóa không còn tồn tại, hãy tải lại mặt bằng.");
            if (busy.contains(id))
                throw conflict(
                        "Bàn "
                                + t.getCode()
                                + " đang có khách, đang dọn hoặc còn lịch giữ nên chưa xóa được.");
            codes.remove(id);
        }
        for (TableLayout t : tableLayouts) {
            RestaurantTable table = tableById.get(t.id());
            if (table == null || deleted.contains(t.id()))
                throw conflict("Bàn không còn tồn tại, hãy tải lại mặt bằng.");
            requireArea(areaById, t.areaId());
            String code = code(t.code());
            int seats = seats(t.seats());
            placement(t.x(), t.y(), t.w(), t.h(), t.rotation(), t.shape());
            if (busy.contains(t.id())
                    && (!code.equals(table.getCode()) || seats != table.getCapacity()))
                throw conflict(
                        "Bàn "
                                + table.getCode()
                                + " đang phục vụ hoặc còn lịch giữ: chỉ được đổi vị trí, chưa đổi mã hay số ghế.");
            codes.put(t.id(), code);
        }
        List<String> createdCodes = new java.util.ArrayList<>();
        for (NewTable t : created) {
            requireArea(areaById, t.areaId());
            createdCodes.add(code(t.code()));
            seats(t.seats());
            placement(t.x(), t.y(), t.w(), t.h(), t.rotation(), t.shape());
        }
        List<String> allCodes = new java.util.ArrayList<>(codes.values());
        allCodes.addAll(createdCodes);
        requireUnique(allCodes, "Mã bàn bị trùng: ");
        requireCapacity(areaById, tableById, deleted, tableLayouts, created);

        // Apply. Deletes and temporary names go first so swapped codes or names never collide.
        deleted.forEach(id -> tables.delete(tableById.get(id)));
        for (AreaLayout a : areaLayouts) {
            Area area = areaById.get(a.id());
            if (!area.getName().equals(areaNames.get(a.id()))) area.setName("~" + area.getId());
        }
        for (TableLayout t : tableLayouts) {
            RestaurantTable table = tableById.get(t.id());
            if (!table.getCode().equals(codes.get(t.id())))
                table.setCode("~" + table.getId().toString().substring(0, 28));
        }
        em.flush();
        for (AreaLayout a : areaLayouts) {
            Area area = areaById.get(a.id());
            area.setName(areaNames.get(a.id()));
            area.setPlanX(a.x());
            area.setPlanY(a.y());
            area.setPlanW(a.w());
            area.setPlanH(a.h());
        }
        for (TableLayout t : tableLayouts) {
            RestaurantTable table = tableById.get(t.id());
            Area area = areaById.get(t.areaId());
            if (!area.getId().equals(table.getArea().getId())) table.setFloorSlot(null);
            table.setArea(area);
            table.setCode(codes.get(t.id()));
            table.setCapacity(t.seats());
            place(table, t.x(), t.y(), t.w(), t.h(), t.rotation(), t.shape());
        }
        for (NewTable t : created) {
            RestaurantTable table = new RestaurantTable();
            table.setArea(areaById.get(t.areaId()));
            table.setCode(code(t.code()));
            table.setCapacity(t.seats());
            table.setStatus(TableStatus.AVAILABLE);
            place(table, t.x(), t.y(), t.w(), t.h(), t.rotation(), t.shape());
            tables.save(table);
        }

        AuditLog log = new AuditLog();
        log.setActor(actor);
        log.setAction("FLOOR_PLAN_UPDATED");
        log.setTargetType("FLOOR_PLAN");
        log.setTargetId(settings.getId());
        log.setDescription(
                "Cập nhật mặt bằng: "
                        + tableLayouts.size()
                        + " bàn, "
                        + areaLayouts.size()
                        + " khu, thêm "
                        + created.size()
                        + " bàn, xóa "
                        + deleted.size()
                        + " bàn");
        auditLogs.save(log);
        return new FloorPlanResponse(settings.getFloorPlanUrl());
    }

    @Override
    public FloorPlanResponse uploadImage(UUID actorId, RestaurantImageRequest req) {
        RestaurantSettings settings = store.lock();
        Employee actor = currentUser.require(actorId, Role.MANAGER);
        if (!imageStorage.isEnabled()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Máy chủ chưa cấu hình lưu trữ ảnh.");
        }
        byte[] bytes = Base64ImageDecoder.decode(req.contentType(), req.data());
        settings.setFloorPlanUrl(imageStorage.uploadRestaurantImage("floor-plan", bytes));
        auditImage(actor, settings, "Đổi ảnh nền mặt bằng");
        return new FloorPlanResponse(settings.getFloorPlanUrl());
    }

    @Override
    public FloorPlanResponse removeImage(UUID actorId) {
        RestaurantSettings settings = store.lock();
        Employee actor = currentUser.require(actorId, Role.MANAGER);
        settings.setFloorPlanUrl(null);
        auditImage(actor, settings, "Dùng lại ảnh nền mặt bằng mặc định");
        return new FloorPlanResponse(null);
    }

    private void auditImage(Employee actor, RestaurantSettings settings, String text) {
        AuditLog log = new AuditLog();
        log.setActor(actor);
        log.setAction("FLOOR_PLAN_UPDATED");
        log.setTargetType("FLOOR_PLAN");
        log.setTargetId(settings.getId());
        log.setDescription(text);
        auditLogs.save(log);
    }

    /** Tables that are serving, being cleaned or held: only their position may change. */
    private Set<UUID> busyTables(Map<UUID, RestaurantTable> tableById) {
        Set<UUID> busy =
                new HashSet<>(
                        reservationTables.findTableIdsByReservationStatusIn(ACTIVE_RESERVATION));
        sessions.findOpenSessionIdsByTable().forEach(r -> busy.add((UUID) r[0]));
        tableById.values().stream()
                .filter(
                        t ->
                                t.getStatus() == TableStatus.OCCUPIED
                                        || t.getStatus() == TableStatus.CLEANING)
                .forEach(t -> busy.add(t.getId()));
        return busy;
    }

    private static void place(
            RestaurantTable table,
            double x,
            double y,
            double w,
            double h,
            int rotation,
            String shape) {
        table.setPlanX(x);
        table.setPlanY(y);
        table.setPlanW(w);
        table.setPlanH(h);
        table.setPlanRotation(rotation);
        table.setPlanShape(shape);
    }

    private static void placement(
            double x, double y, double w, double h, int rotation, String shape) {
        if (!within(x, 0, 100) || !within(y, 0, 100)) throw invalid("Bàn phải nằm trong mặt bằng.");
        if (!within(w, MIN_TABLE, MAX_TABLE) || !within(h, MIN_TABLE, MAX_TABLE))
            throw invalid("Kích thước bàn không hợp lệ.");
        if (rotation < 0 || rotation >= 360) throw invalid("Góc xoay từ 0 đến 359 độ.");
        if (!SHAPES.contains(shape)) throw invalid("Hình dạng bàn không hợp lệ.");
    }

    private static void region(double x, double y, double w, double h) {
        if (!within(x, 0, 100)
                || !within(y, 0, 100)
                || !within(w, MIN_AREA, 100)
                || !within(h, MIN_AREA, 100)
                || x + w > 100 + EDGE
                || y + h > 100 + EDGE) throw invalid("Vùng khu vực phải nằm trong mặt bằng.");
    }

    private static boolean within(double value, double min, double max) {
        return Double.isFinite(value) && value >= min && value <= max;
    }

    private static String name(String raw) {
        String name = raw == null ? "" : raw.strip();
        if (name.isEmpty() || name.length() > 100) throw invalid("Tên khu vực từ 1 đến 100 ký tự.");
        return name;
    }

    private static String code(String raw) {
        String code = raw == null ? "" : raw.strip();
        if (code.isEmpty() || code.length() > 30 || code.startsWith("~"))
            throw invalid("Mã bàn từ 1 đến 30 ký tự.");
        return code;
    }

    private static int seats(Integer seats) {
        if (seats == null || seats < 1 || seats > MAX_SEATS)
            throw invalid("Số ghế phải từ 1 đến " + MAX_SEATS + ".");
        return seats;
    }

    private static void requireArea(Map<UUID, Area> areaById, UUID id) {
        if (!areaById.containsKey(id))
            throw conflict("Khu vực không còn tồn tại, hãy tải lại mặt bằng.");
    }

    private static void requireUnique(java.util.Collection<String> values, String message) {
        Set<String> seen = new HashSet<>();
        for (String value : values) if (!seen.add(value)) throw conflict(message + value + ".");
    }

    /** Final count per area stays within its capacity (6 / 6 / 12). */
    private static void requireCapacity(
            Map<UUID, Area> areaById,
            Map<UUID, RestaurantTable> tableById,
            Set<UUID> deleted,
            List<TableLayout> layouts,
            List<NewTable> created) {
        Map<UUID, UUID> areaOf = new HashMap<>();
        tableById.values().stream()
                .filter(t -> !deleted.contains(t.getId()))
                .forEach(t -> areaOf.put(t.getId(), t.getArea().getId()));
        layouts.forEach(t -> areaOf.put(t.id(), t.areaId()));
        Map<UUID, Integer> count = new HashMap<>();
        areaOf.values().forEach(id -> count.merge(id, 1, Integer::sum));
        created.forEach(t -> count.merge(t.areaId(), 1, Integer::sum));
        count.forEach(
                (id, n) -> {
                    Area area = areaById.get(id);
                    int limit = TableServiceImpl.capacity(area);
                    if (n > limit)
                        throw conflict("Khu " + area.getName() + " tối đa " + limit + " bàn.");
                });
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }

    private static ApiException conflict(String message) {
        return ApiException.conflict(message);
    }
}
