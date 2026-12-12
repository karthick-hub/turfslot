package com.turfslot.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Closes the loop on "unknown" payments.
 *
 * A payment stays PENDING when the gateway timed out or the app crashed between charging and
 * recording. Every minute, for payments PENDING longer than 5 minutes, we ASK the gateway what
 * really happened and feed that answer into the normal finalize step:
 *   charged     -> SUCCESS (may confirm the booking) or REFUND_PENDING (booking already gone)
 *   not found   -> FAILED  (the player can pay again)
 *   still unsure (gateway error) -> leave it, try next minute
 */
@Component
public class ReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationJob.class);

    private final PaymentRepository payments;
    private final PaymentGateway gateway;
    private final PaymentTxService tx;
    private final Clock clock;
    private final Duration staleAfter;

    public ReconciliationJob(PaymentRepository payments, PaymentGateway gateway, PaymentTxService tx, Clock clock,
                             @Value("${app.reconciliation.stale-after-minutes}") long staleMinutes) {
        this.payments = payments;
        this.gateway = gateway;
        this.tx = tx;
        this.clock = clock;
        this.staleAfter = Duration.ofMinutes(staleMinutes);
    }

    @Scheduled(fixedDelayString = "${app.reconciliation.job-delay-ms}")
    public void run() {
        reconcile(clock.instant());
    }

    public int reconcile(Instant now) {
        List<Long> ids = payments.findStalePendingIds(now.minus(staleAfter), PageRequest.of(0, 100));
        int resolved = 0;
        for (Long id : ids) {
            PaymentGateway.GatewayResult truth;
            try {
                truth = gateway.status(id);
            } catch (RuntimeException e) {
                log.warn("Gateway status check failed for payment {}; will retry", id, e);
                continue;
            }
            if (truth == null) {
                truth = PaymentGateway.GatewayResult.declined("Gateway has no record of this charge");
            }
            try {
                tx.finalizePayment(id, truth);
                resolved++;
                log.info("Reconciled payment {} -> {}", id, truth.success() ? "charged" : "not charged");
            } catch (RuntimeException e) {
                log.error("Finalizing reconciled payment {} failed", id, e);
            }
        }
        return resolved;
    }
}
