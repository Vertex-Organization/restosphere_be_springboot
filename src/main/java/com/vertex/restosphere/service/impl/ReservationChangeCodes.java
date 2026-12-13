package com.vertex.restosphere.service.impl;

import static com.vertex.restosphere.common.util.Values.invalid;

import com.vertex.restosphere.exception.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * One-time codes mailed to the booking's email before a guest may change it, and the short-lived
 * grant a correct code buys. Kept in memory (single instance, like {@code PublicRateLimiter}): a
 * restart only means asking for a new code. Codes are stored hashed.
 */
@Component
public class ReservationChangeCodes {
    static final Duration CODE_TTL = Duration.ofMinutes(10);
    static final Duration RESEND_AFTER = Duration.ofSeconds(60);
    static final Duration GRANT_TTL = Duration.ofMinutes(30);
    static final int MAX_ATTEMPTS = 5;

    private record Code(String hash, Instant expires, Instant sentAt, int attempts) {}

    private record Grant(String reservationId, Instant expires) {}

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Code> codes = new ConcurrentHashMap<>();
    private final Map<String, Grant> grants = new ConcurrentHashMap<>();
    private Clock clock = Clock.systemUTC();

    /** Lets tests move time forward instead of waiting. */
    public void useClock(Clock clock) {
        this.clock = clock;
    }

    public Clock clock() {
        return clock;
    }

    /** A fresh 6-digit code for the booking; refused within 60 seconds of the last one. */
    public String issue(String reservationId) {
        var now = clock.instant();
        prune(now);
        var last = codes.get(reservationId);
        if (last != null && last.sentAt().plus(RESEND_AFTER).isAfter(now)) {
            long wait = Duration.between(now, last.sentAt().plus(RESEND_AFTER)).toSeconds() + 1;
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Vui lòng đợi " + wait + " giây rồi nhận mã mới.",
                    "otp");
        }
        String code = "%06d".formatted(random.nextInt(1_000_000));
        codes.put(reservationId, new Code(hash(code), now.plus(CODE_TTL), now, 0));
        return code;
    }

    /** Checks the code and returns a grant token for this booking; 5 wrong tries burn the code. */
    public String verify(String reservationId, String code) {
        var now = clock.instant();
        var current = codes.get(reservationId);
        if (current == null || !current.expires().isAfter(now)) {
            codes.remove(reservationId);
            throw invalid("otp", "Mã OTP đã hết hạn hoặc chưa được gửi. Hãy nhận mã mới.");
        }
        boolean match =
                code != null
                        && MessageDigest.isEqual(
                                hash(code.trim()).getBytes(StandardCharsets.UTF_8),
                                current.hash().getBytes(StandardCharsets.UTF_8));
        if (!match) {
            int left = MAX_ATTEMPTS - current.attempts() - 1;
            if (left <= 0) {
                codes.remove(reservationId);
                throw invalid("otp", "Nhập sai quá " + MAX_ATTEMPTS + " lần. Hãy nhận mã mới.");
            }
            codes.put(
                    reservationId,
                    new Code(
                            current.hash(),
                            current.expires(),
                            current.sentAt(),
                            current.attempts() + 1));
            throw invalid("otp", "Mã OTP không đúng. Còn " + left + " lần thử.");
        }
        codes.remove(reservationId);
        var bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        grants.put(token, new Grant(reservationId, now.plus(GRANT_TTL)));
        return token;
    }

    /** The booking a grant token was issued for. */
    public String reservationFor(String token) {
        var grant = token == null ? null : grants.get(token);
        if (grant == null || !grant.expires().isAfter(clock.instant()))
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "Phiên đổi thông tin đã hết hạn. Vui lòng nhận mã OTP mới.",
                    "token");
        return grant.reservationId();
    }

    /** A grant is used once: after a successful change a new code is needed. */
    public void spend(String token) {
        if (token != null) grants.remove(token);
    }

    private void prune(Instant now) {
        if (codes.size() > 1000) codes.values().removeIf(c -> !c.expires().isAfter(now));
        if (grants.size() > 1000) grants.values().removeIf(g -> !g.expires().isAfter(now));
    }

    private static String hash(String code) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
