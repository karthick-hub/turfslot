package com.turfslot.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Sends REFUND_PENDING payments back through the gateway. Same shape as payments:
 * read (no lock) -> gateway call (no transaction) -> record result in a short transaction.
 */
@Component
public class RefundJob {

    private static final Logger log = LoggerFactory.getLogger(RefundJob.class);
    private static final int BATCH = 50;

    private final PaymentRepository payments;
    private final PaymentGateway gateway;
    private final PaymentTxService tx;
    private final Clock clock;

    public RefundJob(PaymentRepository payments, PaymentGateway gateway, PaymentTxService tx, Clock clock) {
        this.payments = payments;
        this.gateway = gateway;
        this.tx = tx;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.refund.job-delay-ms}")
    public void run() {
        processDue(clock.instant());
    }

    /** Returns how many refunds succeeded. Public so tests can pass a future "now" to skip backoff waits. */
    public int processDue(Instant now) {
        List<Long> ids = payments.findRefundDueIds(now, PageRequest.of(0, BATCH));
        int done = 0;
        for (Long id : ids) {
            Payment p = payments.findById(id).orElse(null);
            if (p == null || p.getStatus() != Payment.Status.REFUND_PENDING) continue;

            PaymentGateway.GatewayResult result;
            try {
                result = gateway.refund(p.getId(), p.getGatewayRef(), p.getRefundAmount());
                if (result == null) result = PaymentGateway.GatewayResult.declined("No response from gateway");
            } catch (RuntimeException e) {
                // Safe to treat as failure and retry: refund() is idempotent on paymentId.
                result = PaymentGateway.GatewayResult.declined("Gateway error: " + e.getMessage());
            }
            try {
                if (tx.recordRefund(id, result, now)) done++;
            } catch (RuntimeException e) {
                log.error("Recording refund result for payment {} failed", id, e);
            }
        }
        return done;
    }
}
