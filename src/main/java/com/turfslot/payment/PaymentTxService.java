package com.turfslot.payment;

import com.turfslot.audit.AuditService;
import com.turfslot.auth.AuthUser;
import com.turfslot.booking.Booking;
import com.turfslot.booking.BookingParticipant;
import com.turfslot.booking.BookingParticipantRepository;
import com.turfslot.booking.BookingRepository;
import com.turfslot.booking.BookingService;
import com.turfslot.booking.BookingStatus;
import com.turfslot.common.exception.ConflictException;
import com.turfslot.common.exception.NotFoundException;
import com.turfslot.notification.OutboxEvent;
import com.turfslot.notification.OutboxService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;

/**
 * The short DB transactions around gateway calls. Kept in a separate bean from PaymentService/RefundJob
 * so @Transactional proxies apply (self-invocation would skip them).
 */
@Service
public class PaymentTxService {

    public record Reservation(Payment payment, boolean created) { }

    private final PaymentRepository payments;
    private final BookingRepository bookings;
    private final BookingParticipantRepository participants;
    private final BookingService bookingService;
    private final OutboxService outbox;
    private final AuditService audit;
    private final Clock clock;
    private final int maxRefundAttempts;

    public PaymentTxService(PaymentRepository payments, BookingRepository bookings,
                            BookingParticipantRepository participants, BookingService bookingService,
                            OutboxService outbox, AuditService audit, Clock clock, @Value("${app.refund.max-attempts}") int maxRefundAttempts) {
        this.payments = payments;
        this.bookings = bookings;
        this.participants = participants;
        this.bookingService = bookingService;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
        this.maxRefundAttempts = maxRefundAttempts;
    }

    /**
     * TX 1: validate and create a PENDING payment.
     * PENDING amounts count as "reserved", so two players paying the last ₹250 at the same moment
     * can't both be charged: the booking row lock makes them take turns, and the second sees remaining = 0.
     */
    @Transactional
    public Reservation reserve(AuthUser user, Long bookingId, Payment.Type type, String idempotencyKey) {
        // Lock FIRST, then look up the key: a duplicate request waiting on this lock will see the
        // first request's committed payment and replay it instead of creating a second one.
        Booking booking = bookings.findByIdForUpdate(bookingId)
                .orElseThrow(() -> new NotFoundException("Booking " + bookingId + " not found"));

        var existing = payments.findByUserIdAndIdempotencyKey(user.id(), idempotencyKey);
        if (existing.isPresent()) {
            return new Reservation(existing.get(), false);
        }

        Instant now = clock.instant();
        BookingParticipant participant = participants.findByBookingIdAndUserId(bookingId, user.id())
                .orElseThrow(() -> new AccessDeniedException("Join the booking before paying"));
        if (payments.existsByParticipantIdAndStatus(participant.getId(), Payment.Status.PENDING)) {
            throw new ConflictException("You already have a payment in progress for this booking");
        }

        // Swap: a waitlisted replacement pays a CONFIRMED booking to take a dropping player's place.
        if (booking.getStatus() == BookingStatus.CONFIRMED && type == Payment.Type.SHARE
                && participant.hasOpenOffer(now)) {
            return created(payments.save(new Payment(bookingId, participant.getId(), user.id(), type,
                    participant.getShareAmount(), idempotencyKey, now)));
        }

        if (booking.getStatus() != BookingStatus.HELD) {
            throw new ConflictException("Booking is " + booking.getStatus() + "; payments are closed");
        }
        if (booking.isHoldExpired(now)) {
            throw new ConflictException("The 15-minute hold has expired");
        }

        BigDecimal reserved = payments.sumAmount(bookingId, EnumSet.of(Payment.Status.PENDING, Payment.Status.SUCCESS));
        BigDecimal remaining = booking.getTotalAmount().subtract(reserved);
        if (remaining.signum() <= 0) {
            throw new ConflictException("Booking is already fully funded");
        }

        BigDecimal amount;
        if (type == Payment.Type.SHARE) {
            if (participant.getStatus() == BookingParticipant.Status.PAID) {
                throw new ConflictException("You already paid your share");
            }
            if (participant.getStatus() != BookingParticipant.Status.JOINED) {
                throw new ConflictException("You are no longer part of this booking");
            }
            // Last payer pays only what's left, so we never collect more than the turf price.
            amount = participant.getShareAmount().min(remaining);
        } else {
            if (!booking.isCaptain(user.id())) {
                throw new AccessDeniedException("Only the captain can cover the remaining amount");
            }
            long paid = participants.countByBookingIdAndStatus(bookingId, BookingParticipant.Status.PAID);
            if (paid < booking.getMinPlayers()) {
                throw new ConflictException("Captain can cover only after " + booking.getMinPlayers()
                        + " players have paid (currently " + paid + ")");
            }
            amount = remaining;
        }

        return created(payments.save(new Payment(bookingId, participant.getId(), user.id(), type, amount,
                idempotencyKey, now)));
    }

    private static Reservation created(Payment p) {
        return new Reservation(p, true);
    }

    /**
     * TX 2: record the gateway result. Idempotent: a payment that is no longer PENDING is returned as is.
     * If the collected total now covers the price, the booking is confirmed in the same transaction.
     */
    @Transactional
    public Payment finalizePayment(Long paymentId, PaymentGateway.GatewayResult result) {
        Long bookingId = payments.findBookingIdById(paymentId)
                .orElseThrow(() -> new NotFoundException("Payment " + paymentId + " not found"));
        Booking booking = bookings.findByIdForUpdate(bookingId).orElseThrow();
        Payment payment = payments.findById(paymentId).orElseThrow();   // read AFTER taking the lock
        if (payment.getStatus() != Payment.Status.PENDING) {
            return payment;
        }

        Instant now = clock.instant();
        if (!result.success()) {
            payment.markFailed(result.failureReason(), now);
            auditPayment(payment, "PAYMENT_FAILED", result.failureReason());
            return payment;
        }

        BookingParticipant participant = participants.findById(payment.getParticipantId()).orElseThrow();

        if (booking.getStatus() == BookingStatus.CONFIRMED && participant.hasOpenOffer(now)) {
            completeSwap(booking, participant, payment, result.gatewayRef(), now);
            return payment;
        }
        if (booking.getStatus() != BookingStatus.HELD) {
            // Charged, but the hold expired / booking cancelled / swap offer lapsed meanwhile.
            payment.markRefundPending(result.gatewayRef(), now);
            auditPayment(payment, "PAYMENT_LATE_REFUND", "charged after booking became " + booking.getStatus());
            return payment;
        }

        payment.markSuccess(result.gatewayRef(), now);
        auditPayment(payment, "PAYMENT_SUCCESS", payment.getType() + " Rs " + payment.getAmount());
        if (payment.getType() == Payment.Type.SHARE) {
            participant.markPaid();
        }

        BigDecimal collected = payments.sumAmount(bookingId, EnumSet.of(Payment.Status.SUCCESS));
        if (collected.compareTo(booking.getTotalAmount()) >= 0) {
            bookingService.confirmFunded(booking);
        }
        return payment;
    }

    /** Replacement paid: they're in, the dropping player is out and gets a full refund. Booking stays CONFIRMED. */
    private void completeSwap(Booking booking, BookingParticipant replacement, Payment payment, String ref, Instant now) {
        payment.markSuccess(ref, now);
        replacement.markPaid();
        auditPayment(payment, "SWAP_COMPLETED", "replaces participant " + replacement.getReplacesParticipantId());
        BookingParticipant leaver = participants.findById(replacement.getReplacesParticipantId()).orElseThrow();
        leaver.drop();
        outbox.record(OutboxEvent.Type.SWAP_COMPLETED, leaver.getUserId(), booking.getId(),
                "Your replacement has paid. You are out of booking #" + booking.getId() + " and will be refunded.");
        outbox.record(OutboxEvent.Type.SWAP_COMPLETED, replacement.getUserId(), booking.getId(),
                "You're in! Booking #" + booking.getId() + " is confirmed for you.");
        // Bulk update last: it flushes the changes above, then clears the persistence context.
        payments.markParticipantRefundPending(leaver.getId(), now);
    }

    private void auditPayment(Payment p, String action, String details) {
        audit.record(p.getUserId(), action, AuditService.Entity.PAYMENT, p.getId(), details);
    }

    /** Record a refund attempt. Returns true if the refund went through. */
    @Transactional
    public boolean recordRefund(Long paymentId, PaymentGateway.GatewayResult result, Instant now) {
        Payment p = payments.findByIdForUpdate(paymentId).orElseThrow();
        if (p.getStatus() != Payment.Status.REFUND_PENDING) {
            return false;   // another run already handled it
        }
        if (result.success()) {
            p.markRefunded(result.gatewayRef(), now);
            audit.record(null, "REFUND_DONE", AuditService.Entity.PAYMENT, p.getId(), "Rs " + p.getRefundAmount());
            outbox.record(OutboxEvent.Type.REFUND_PROCESSED, p.getUserId(), p.getBookingId(),
                    "Refund of ₹" + p.getRefundAmount() + " processed (ref " + result.gatewayRef() + ")");
            return true;
        }
        if (p.refundAttemptFailed(result.failureReason(), maxRefundAttempts, now)) {
            outbox.record(OutboxEvent.Type.REFUND_FAILED, p.getUserId(), p.getBookingId(),
                    "We couldn't refund ₹" + p.getRefundAmount() + " automatically. Our team will contact you.");
        }
        return false;
    }
}
