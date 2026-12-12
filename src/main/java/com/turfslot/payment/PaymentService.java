package com.turfslot.payment;

import com.turfslot.auth.AuthUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Payment flow, deliberately NOT one big @Transactional:
 *
 *   TX1 reserve (lock booking, create PENDING)  ->  gateway call (no DB lock held)  ->  TX2 finalize
 *
 * Why? A gateway call can take seconds. Holding a row lock or DB connection that long would block
 * every other player of the booking and drain the connection pool.
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    public record PayResult(Payment payment, boolean replayed) { }

    private final PaymentTxService tx;
    private final PaymentGateway gateway;
    private final PaymentRepository payments;

    public PaymentService(PaymentTxService tx, PaymentGateway gateway, PaymentRepository payments) {
        this.tx = tx;
        this.gateway = gateway;
        this.payments = payments;
    }

    public PayResult pay(AuthUser user, Long bookingId, Payment.Type type, String idempotencyKey) {
        PaymentTxService.Reservation reservation;
        try {
            reservation = tx.reserve(user, bookingId, type, idempotencyKey);
        } catch (DataIntegrityViolationException e) {
            // Two identical requests raced past the lookup; the UNIQUE(user_id, idempotency_key)
            // constraint stopped the second insert. Replay the winner's payment.
            Payment winner = payments.findByUserIdAndIdempotencyKey(user.id(), idempotencyKey).orElseThrow(() -> e);
            reservation = new PaymentTxService.Reservation(winner, false);
        }

        Payment payment = reservation.payment();
        if (!payment.getBookingId().equals(bookingId) || payment.getType() != type) {
            throw new IllegalArgumentException("Idempotency-Key was already used for a different request");
        }
        if (!reservation.created()) {
            // Replay: same answer as the first time, no second charge. If the first request is still
            // talking to the gateway this shows PENDING; the client should poll GET /api/bookings/{id}.
            return new PayResult(payment, true);
        }

        PaymentGateway.GatewayResult result;
        try {
            result = gateway.charge(payment.getId(), user.id(), payment.getAmount());
        } catch (RuntimeException e) {
            // Timeout / network error: money may or may not have moved. Do NOT mark FAILED (the user
            // might retry and pay twice). Leave PENDING; Week 5 reconciliation job asks the gateway.
            log.warn("Gateway error for payment {}; leaving PENDING for reconciliation", payment.getId(), e);
            return new PayResult(payment, false);
        }
        return new PayResult(tx.finalizePayment(payment.getId(), result), false);
    }
}
