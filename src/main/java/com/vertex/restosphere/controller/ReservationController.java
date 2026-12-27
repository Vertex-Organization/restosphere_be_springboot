package com.vertex.restosphere.controller;

import com.vertex.restosphere.dto.request.PaymentStatusRequest;
import com.vertex.restosphere.dto.response.PaymentStatusResponse;
import com.vertex.restosphere.security.PublicRateLimiter;
import com.vertex.restosphere.service.PayosPaymentQueries;
import com.vertex.restosphere.service.ReservationChanges;
import com.vertex.restosphere.service.ReservationWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/reservations")
public class ReservationController {
    private final ReservationWorkflow service;
    private final PublicRateLimiter limiter;
    private final PayosPaymentQueries queries;
    private final ReservationChanges changes;

    @GetMapping("/settings")
    public Map<String, Object> settings() {
        return service.settings();
    }

    // Called on every change of date, time or guests, so it is not counted by the shared limiter
    // (that would block the submit); only a lookup by booking code is.
    @PostMapping("/availability")
    public Map<String, Object> availability(
            @RequestBody Map<String, Object> input, HttpServletRequest req) {
        if (!Objects.toString(input.get("code"), "").isBlank()) limiter.check(req);
        return service.availability(input);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(
            @RequestBody Map<String, Object> input, HttpServletRequest req) {
        limiter.check(req);
        return service.createPublic(input);
    }

    @PostMapping("/lookup")
    public Map<String, Object> lookup(
            @RequestBody Map<String, Object> input, HttpServletRequest req) {
        limiter.check(req);
        return service.lookup(input);
    }

    // TODO(confirm): new public endpoint, required by the master prompt for /payment/result. POST
    // because it carries the guest's code and phone; rate limited like the other public calls.
    @PostMapping("/payment-status")
    public PaymentStatusResponse paymentStatus(
            @Valid @RequestBody PaymentStatusRequest input, HttpServletRequest req) {
        limiter.check(req);
        return queries.publicStatus(input.orderCode(), input.code(), input.phone());
    }

    @PostMapping("/cancel")
    public Map<String, Object> cancel(
            @RequestBody Map<String, Object> input, HttpServletRequest req) {
        limiter.check(req);
        return service.cancelPublic(input);
    }

    @PostMapping("/search")
    public Map<String, Object> search(
            @RequestBody Map<String, Object> input, HttpServletRequest req) {
        limiter.check(req);
        return service.search(input);
    }

    @PostMapping("/change/cancel")
    public Map<String, Object> cancelWithCode(
            @RequestBody Map<String, Object> input, HttpServletRequest req) {
        limiter.check(req);
        return changes.cancel(input);
    }

    // A guest changes their own booking only after a one-time code mailed to the booking's email.
    @PostMapping("/change/otp")
    public Map<String, Object> sendChangeCode(
            @RequestBody Map<String, Object> input, HttpServletRequest req) {
        limiter.check(req);
        return changes.sendCode(input);
    }

    @PostMapping("/change/verify")
    public Map<String, Object> verifyChangeCode(
            @RequestBody Map<String, Object> input, HttpServletRequest req) {
        limiter.check(req);
        return changes.verify(input);
    }

    @PostMapping("/change")
    public Map<String, Object> change(
            @RequestBody Map<String, Object> input, HttpServletRequest req) {
        limiter.check(req);
        return changes.change(input);
    }
}
