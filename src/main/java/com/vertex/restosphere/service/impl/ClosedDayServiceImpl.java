package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.AdminAuditAction;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.dto.request.ClosedDayRequest;
import com.vertex.restosphere.dto.response.ClosedDayResponse;
import com.vertex.restosphere.entity.ClosedDay;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.RestaurantSettings;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.ClosedDayRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.ClosedDayService;
import com.vertex.restosphere.service.ServiceWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ClosedDayServiceImpl implements ClosedDayService {
    static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final WorkspaceStore store;
    private final CurrentUserService currentUser;
    private final ClosedDayRepository closedDays;
    private final ServiceWorkflow events;

    @Override
    @Transactional(readOnly = true)
    public List<ClosedDayResponse> list(UUID actorId) {
        currentUser.require(actorId, Role.ADMIN);
        return closedDays.findByDayGreaterThanEqualOrderByDayAsc(today()).stream()
                .map(ClosedDayResponse::from)
                .toList();
    }

    @Override
    public ClosedDayResponse create(UUID actorId, ClosedDayRequest request) {
        RestaurantSettings settings = store.lock();
        Employee actor = currentUser.require(actorId, Role.ADMIN);
        ZoneId zone = ZoneId.of(settings.getTimezone());
        LocalDate day = request.day();
        if (day.isBefore(LocalDate.now(zone))) {
            throw ApiException.badRequest("day", "Không thể khai báo ngày nghỉ trong quá khứ.");
        }
        if (closedDays.existsByDay(day)) {
            throw ApiException.conflict("Ngày này đã là ngày nghỉ.");
        }
        int active = activeBookings(day, zone);
        if (active > 0) {
            throw ApiException.conflict(
                    "Ngày "
                            + day.format(DAY_FORMAT)
                            + " còn "
                            + active
                            + " lịch đặt chưa xử lý, hãy dời hoặc hủy trước khi khai báo ngày"
                            + " nghỉ.");
        }
        ClosedDay closed = new ClosedDay();
        closed.setDay(day);
        closed.setReason(
                request.reason() == null || request.reason().isBlank()
                        ? null
                        : request.reason().strip());
        closed.setCreatedBy(actor);
        closedDays.save(closed);
        settings.setRevision(settings.getRevision() + 1);
        audit(actor, AdminAuditAction.CLOSED_DAY_ADDED, closed);
        return ClosedDayResponse.from(closed);
    }

    @Override
    public void delete(UUID actorId, UUID id) {
        RestaurantSettings settings = store.lock();
        Employee actor = currentUser.require(actorId, Role.ADMIN);
        ClosedDay closed =
                closedDays
                        .findById(id)
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.NOT_FOUND, "Không tìm thấy ngày nghỉ."));
        closedDays.delete(closed);
        settings.setRevision(settings.getRevision() + 1);
        audit(actor, AdminAuditAction.CLOSED_DAY_DELETED, closed);
    }

    private int activeBookings(LocalDate day, ZoneId zone) {
        return store.query(
                        Reservation.class,
                        "from Reservation r where r.status in ?1 and r.startsAt>=?2 and"
                                + " r.startsAt<?3",
                        ReservationWorkflowImpl.ACTIVE,
                        day.atStartOfDay(zone).toInstant(),
                        day.plusDays(1).atStartOfDay(zone).toInstant())
                .size();
    }

    private LocalDate today() {
        return LocalDate.now(ZoneId.of(store.lock().getTimezone()));
    }

    private void audit(Employee actor, AdminAuditAction action, ClosedDay closed) {
        events.audit(
                actor,
                action.name(),
                closed.getId(),
                "CLOSED_DAY",
                "Ngày nghỉ " + closed.getDay().format(DAY_FORMAT));
    }
}
