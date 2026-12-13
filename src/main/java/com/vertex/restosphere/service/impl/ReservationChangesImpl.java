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
        reservations.requireGuestChangeAllowed(r);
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
        reservations.requireGuestChangeAllowed(r);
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
