package com.turfslot.payment;

import java.math.BigDecimal;

/**
 * Port to the outside payment provider. MockPaymentGateway today; a RazorpayGateway (test mode)
 * can be added later without touching business logic.
 *
 * Contract: charge() must be idempotent on paymentId (Razorpay/Stripe use an order id the same way),
 * so retrying after a timeout never charges twice.
 * May throw on network errors/timeouts: the outcome is then UNKNOWN, not failed.
 */
public interface PaymentGateway {

    GatewayResult charge(Long paymentId, Long userId, BigDecimal amount);

    /**
     * "What happened to this payment?" Used by reconciliation after a timeout.
     * Returns null if the gateway never received the charge (safe to treat as failed).
     */
    GatewayResult status(Long paymentId);

    /** Idempotent on paymentId too: retrying a refund never refunds twice. */
    GatewayResult refund(Long paymentId, String gatewayRef, BigDecimal amount);

    record GatewayResult(boolean success, String gatewayRef, String failureReason) {
        public static GatewayResult ok(String ref) { return new GatewayResult(true, ref, null); }
        public static GatewayResult declined(String reason) { return new GatewayResult(false, null, reason); }
    }
}
