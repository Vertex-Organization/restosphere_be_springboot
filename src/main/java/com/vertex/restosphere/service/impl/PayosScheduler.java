package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.service.PayosPayments;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls payOS for links still waiting, so payment is recorded even when the webhook never arrives. */
@Component
@RequiredArgsConstructor
public class PayosScheduler {
    private final PayosPayments payosPayments;

    @Scheduled(initialDelay = 15000, fixedDelayString = "${app.payos.reconcile-delay-ms:15000}")
    public void reconcilePending() {
        payosPayments.reconcilePending();
    }
}
