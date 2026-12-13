package com.vertex.restosphere.service.impl;

import static com.vertex.restosphere.common.util.Values.*;

import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.service.ReservationChanges;
import com.vertex.restosphere.service.ReservationWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ReservationChangesImpl implements ReservationChanges {
    private final ReservationWorkflow reservations;
    private final ReservationChangeCodes codes;
    private final ReservationMailer mailer;
    private final WorkspaceStore db;

    @Override
    public Map<String, Object> sendCode(Map<String, Object> input) {
        var r = reservations.findForChange(input);
        requireAllowed(r, input);
        if (r.getEmail() == null || r.getEmail().isBlank())
            throw ApiException.conflict(
                    "Lịch này không có email nên không đổi online được. Vui lòng gọi nhà hàng"
                            + hotline()
                            + ".");
        String code = codes.issue(id(r));
        if (!mailer.sendChangeCode(r, code, (int) ReservationChangeCodes.CODE_TTL.toMinutes()))
            throw ApiException.conflict(
                    "Hiện chưa gửi được email. Vui lòng thử lại sau hoặc gọi nhà hàng"
                            + hotline()
                            + ".");
        return map(
                "email",
                maskEmail(r.getEmail()),
                "resendAfterSeconds",
                ReservationChangeCodes.RESEND_AFTER.toSeconds(),
                "expiresInSeconds",
                ReservationChangeCodes.CODE_TTL.toSeconds());
    }

    @Override
    public Map<String, Object> verify(Map<String, Object> input) {
        var r = reservations.findForChange(input);
        requireAllowed(r, input);
        String token = codes.verify(id(r), required(input, "otp", 10));
        return map("token", token, "reservation", reservations.publicView(r));
    }

    @Override
    public Map<String, Object> change(Map<String, Object> input) {
        String token = text(input, "token");
        var r = db.get(Reservation.class, codes.reservationFor(token));
        var view = reservations.changePublic(r, input);
        codes.spend(token);
        return view;
    }

    @Override
    public Map<String, Object> cancel(Map<String, Object> input) {
        String token = text(input, "token");
        var r = db.get(Reservation.class, codes.reservationFor(token));
        var view = reservations.cancelByGuest(r, text(input, "reason"));
        codes.spend(token);
        return view;
    }

    // Cancelling is allowed up to the booking time; changing has the stricter guest-change rules.
    private void requireAllowed(Reservation r, Map<String, Object> input) {
        if (!"cancel".equals(text(input, "purpose"))) {
            reservations.requireGuestChangeAllowed(r);
            return;
        }
        boolean open =
                r.getStatus() == Reservation.Status.PENDING
                        || r.getStatus() == Reservation.Status.CONFIRMED;
        if (!open || !r.getStartsAt().isAfter(java.time.Instant.now()))
            throw ApiException.conflict("Lịch này không còn hủy được.");
    }

    private String hotline() {
        String phone = db.lock().getPhone();
        return phone == null || phone.isBlank() ? "" : " " + phone;
    }

    /** "khoa.le@gmail.com" shown as "k***e@gmail.com", so the guest knows where to look. */
    static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 0) return "***";
        String name = email.substring(0, at);
        String shown =
                name.length() <= 2
                        ? name.charAt(0) + "***"
                        : name.charAt(0) + "***" + name.charAt(name.length() - 1);
        return shown + email.substring(at);
    }
}
