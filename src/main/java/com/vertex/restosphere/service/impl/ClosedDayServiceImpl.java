package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.AdminAuditAction;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.dto.request.ClosedDayRequest;
import com.vertex.restosphere.dto.response.ClosedDayResponse;
import com.vertex.restosphere.entity.AuditLog;
import com.vertex.restosphere.entity.ClosedDay;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.ClosedDayRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.ClosedDayService;
import com.vertex.restosphere.service.WorkspaceStore;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ClosedDayServiceImpl implements ClosedDayService {

    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final ClosedDayRepository closedDays;
    private final WorkspaceStore store;
    private final CurrentUserService currentUser;
    private final AuditLogRepository auditLogs;

    @Override
    @Transactional(readOnly = true)
    public List<ClosedDayResponse> list(UUID actorId) {
        currentUser.require(actorId, Role.ADMIN);
        return closedDays.findAllByOrderByStartDateDesc().stream()
                .map(ClosedDayResponse::from)
                .toList();
    }

    @Override
    public ClosedDayResponse create(UUID actorId, ClosedDayRequest req) {
        var settings = store.lock();
        Employee actor = currentUser.require(actorId, Role.ADMIN);
        var zone = ZoneId.of(settings.getTimezone());
        var start = req.startDate();
        var end = req.endDate() == null ? start : req.endDate();
        if (end.isBefore(start))
            throw ApiException.badRequest("endDate", "Ngày kết thúc phải từ ngày bắt đầu trở đi.");
        // Guests may already be planning inside the open window, so closures go beyond it.
        var firstClosable =
                ReservationWorkflowImpl.lastBookableDate(settings, Instant.now()).plusDays(1);
        if (start.isBefore(firstClosable))
            throw ApiException.badRequest(
                    "startDate",
                    "Chỉ khai ngày nghỉ từ ngày "
                            + firstClosable.format(DAY)
                            + " trở đi (ngoài khoảng khách đang đặt được).");
        if (closedDays.overlaps(start, end))
            throw ApiException.conflict("Khoảng ngày này trùng với ngày nghỉ đã có.");
        long booked = activeBookings(start, end, zone);
        if (booked > 0)
            throw ApiException.conflict(
                    "Còn "
                            + booked
                            + " lịch đặt đang hoạt động trong khoảng ngày này. Hãy dời hoặc hủy"
                            + " các lịch đó trước khi đặt ngày nghỉ.");
        var day = new ClosedDay();
        day.setStartDate(start);
        day.setEndDate(end);
        day.setReason(req.reason() == null || req.reason().isBlank() ? null : req.reason().strip());
        closedDays.save(day);
        settings.setRevision(settings.getRevision() + 1);
        audit(actor, day, "Closed days added: " + range(day));
        return ClosedDayResponse.from(day);
    }

    @Override
    public void delete(UUID actorId, UUID id) {
        var settings = store.lock();
        Employee actor = currentUser.require(actorId, Role.ADMIN);
        var day =
                closedDays
                        .findById(id)
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.NOT_FOUND, "Không tìm thấy ngày nghỉ."));
        closedDays.delete(day);
        settings.setRevision(settings.getRevision() + 1);
        audit(actor, day, "Closed days removed: " + range(day));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClosedDayResponse> upcoming(LocalDate today) {
        return closedDays.findByEndDateGreaterThanEqualOrderByStartDate(today).stream()
                .map(ClosedDayResponse::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ClosedDayResponse> covering(LocalDate day) {
        return closedDays.covering(day).map(ClosedDayResponse::from);
    }

    private long activeBookings(LocalDate start, LocalDate end, ZoneId zone) {
        return store.query(
                        Reservation.class,
                        "from Reservation r where r.status in ?1 and r.startsAt>=?2 and"
                                + " r.startsAt<?3",
                        ReservationWorkflowImpl.ACTIVE,
                        start.atStartOfDay(zone).toInstant(),
                        end.plusDays(1).atStartOfDay(zone).toInstant())
                .size();
    }

    private void audit(Employee actor, ClosedDay day, String description) {
        AuditLog log = new AuditLog();
        log.setActor(actor);
        log.setAction(AdminAuditAction.SETTINGS_UPDATED.name());
        log.setTargetType("CLOSED_DAY");
        log.setTargetId(day.getId());
        log.setDescription(description);
        auditLogs.save(log);
    }

    static String range(ClosedDay d) {
        return d.getStartDate().equals(d.getEndDate())
                ? d.getStartDate().format(DAY)
                : d.getStartDate().format(DAY) + " - " + d.getEndDate().format(DAY);
    }
}
