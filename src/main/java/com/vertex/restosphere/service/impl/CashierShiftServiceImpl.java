package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.dto.request.CashierCloseShiftRequest;
import com.vertex.restosphere.dto.request.CashierOpenShiftRequest;
import com.vertex.restosphere.dto.response.CashierScheduledShiftResponse;
import com.vertex.restosphere.dto.response.CashierShiftResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.CashierShift;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Notification;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.entity.Shift;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.CashierShiftRepository;
import com.vertex.restosphere.repository.PaymentRepository;
import com.vertex.restosphere.repository.ShiftAssignmentRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.CashierShiftService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.WorkspaceCommit;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CashierShiftServiceImpl implements CashierShiftService {
    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final WorkspaceStore store;
    private final WorkspaceCommit writes;
    private final CashierShiftRepository shifts;
    private final ShiftAssignmentRepository assignments;
    private final PaymentRepository payments;
    private final CashierShiftPolicy shiftPolicy;

    @Transactional(readOnly = true)
    @Override
    public List<CashierShiftResponse> list(UUID actorId) {
        currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        if (!shiftPolicy.enabled()) return List.of();
        return shifts.findAllByOrderByOpenedAtAsc().stream()
                .map(this::view)
                .toList();
    }

    // An open shift also reports the cash refunds already paid out, so the screen shows the same
    // expected cash the server will compute at closing.
    private CashierShiftResponse view(CashierShift s) {
        return CashierShiftResponse.from(
                s, s.getClosedAt() == null ? payments.sumCashRefunds(s.getId()) : null);
    }

    @Transactional(readOnly = true)
    @Override
    public List<CashierScheduledShiftResponse> scheduled(UUID actorId) {
        currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        return assignments.findCashierAssignments().stream()
                .map(CashierScheduledShiftResponse::from)
                .toList();
    }

    @Transactional
    @Override
    public CashierShiftResponse open(UUID actorId, CashierOpenShiftRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        shiftPolicy.requireEnabled();
        restaurantLock.acquire();
        String scheduledId = req.scheduledShiftId() == null ? "" : req.scheduledShiftId().trim();
        Shift scheduled = null;
        if (!scheduledId.isEmpty()) {
            scheduled = store.get(Shift.class, scheduledId);
            if (!assignments.existsByShiftIdAndEmployeeId(scheduled.getId(), user.getId())) {
                throw Values.invalid("Scheduled shift is not assigned to this cashier");
            }
            Instant now = Instant.now();
            if (now.isBefore(scheduled.getStartsAt().minusSeconds(1800))
                    || now.isAfter(scheduled.getEndsAt())) {
                throw ApiException.conflict("Outside scheduled shift window");
            }
            if (shifts.existsByCashierIdAndScheduledShiftId(user.getId(), scheduled.getId())) {
                throw ApiException.conflict("Ca đã xếp này đã được mở trước đó.");
            }
        }
        if (shifts.existsByCashierIdAndClosedAtIsNull(user.getId())) {
            throw ApiException.conflict("A shift is already open");
        }
        CashierShift shift = new CashierShift();
        shift.setCashier(user);
        shift.setOpenedAt(Instant.now());
        shift.setOpeningCash(Values.money(req.openingFloat(), "openingFloat"));
        shift.setScheduledShift(scheduled);
        store.save(shift);
        writes.commit(user, "open-shift");
        store.flush();
        return view(shift);
    }

    @Transactional
    @Override
    public CashierShiftResponse close(UUID actorId, UUID shiftId, CashierCloseShiftRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        shiftPolicy.requireEnabled();
        restaurantLock.acquire();
        CashierShift shift = store.get(CashierShift.class, shiftId.toString());
        if (!shift.getCashier().getId().equals(user.getId()) || shift.getClosedAt() != null) {
            throw ApiException.conflict("Shift is not open for this cashier");
        }
        if (payments.existsByCashierShiftIdAndStatus(shift.getId(), Payment.Status.PENDING)) {
            throw ApiException.conflict(
                    "Còn thanh toán payOS đang chờ trong ca này, hãy xử lý trước khi đóng ca.");
        }
        // Once the shift closes a void can no longer be approved, so it must not be left waiting.
        if (!store.query(
                        ApprovalRequest.class,
                        "select r from ApprovalRequest r, Payment p where r.targetId = p.id"
                                + " and r.type = ?1 and r.status = ?2 and p.cashierShift.id = ?3",
                        ApprovalRequest.Type.PAYMENT_VOID,
                        ApprovalRequest.Status.PENDING,
                        shift.getId())
                .isEmpty()) {
            throw ApiException.conflict(
                    "Còn yêu cầu hủy giao dịch đang chờ quản lý duyệt, hãy chờ duyệt hoặc rút yêu"
                            + " cầu trước khi đóng ca.");
        }
        BigDecimal cash = payments.sumCompletedCash(shift.getId());
        // A surplus deposit refunded in cash came out of the drawer, so it is not expected to be there.
        BigDecimal expected =
                shift.getOpeningCash().add(cash).subtract(payments.sumCashRefunds(shift.getId()));
        BigDecimal counted = Values.money(req.countedCash(), "countedCash");
        String note = req.note() == null ? "" : req.note().trim();
        BigDecimal diff = counted.subtract(expected);
        if (diff.signum() != 0 && note.length() < 5) {
            throw ApiException.badRequest(
                    "note", "Tiền đếm lệch tiền dự kiến: ghi chú lý do (ít nhất 5 ký tự).");
        }
        shift.setExpectedCash(expected);
        shift.setCountedCash(counted);
        shift.setNote(note);
        shift.setClosedAt(Instant.now());
        notifyManagers(user, shift, diff);
        writes.commit(user, "close-shift");
        store.flush();
        return CashierShiftResponse.from(shift);
    }

    private void notifyManagers(Employee user, CashierShift shift, BigDecimal diff) {
        String amounts =
                "dự kiến " + vnd(shift.getExpectedCash()) + ", đếm " + vnd(shift.getCountedCash());
        String body =
                diff.signum() == 0
                        ? user.getFullName() + " đã đóng ca, tiền mặt khớp (" + amounts + ")."
                        : user.getFullName()
                                + " đã đóng ca, tiền mặt "
                                + (diff.signum() > 0 ? "thừa " : "thiếu ")
                                + vnd(diff.abs())
                                + " ("
                                + amounts
                                + "). Ghi chú: "
                                + shift.getNote();
        Notification n = new Notification();
        n.setAudienceRole(Role.MANAGER);
        n.setKind("CASHIER_SHIFT_CLOSED");
        n.setTitle(diff.signum() == 0 ? "Thu ngân đã đóng ca" : "Thu ngân đóng ca bị lệch tiền");
        n.setBody(body.length() > 1900 ? body.substring(0, 1900) : body);
        n.setPath(shift.getId().toString());
        store.save(n);
    }

    private static String vnd(BigDecimal amount) {
        return String.format("%,d", amount.longValue()).replace(',', '.') + "đ";
    }
}
