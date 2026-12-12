package com.turfslot.payment;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "payments")
public class Payment {

    public enum Type { SHARE, COVER }

    /**
     * PENDING ──gateway ok──> SUCCESS
     *    │     └─ok, but booking already expired/cancelled──> REFUND_PENDING (Week 4 refunds it)
     *    └──gateway declined──> FAILED
     * A gateway timeout leaves it PENDING: we don't know if money moved. Week 5 reconciliation asks the gateway.
     *
     * SUCCESS ──(booking cancelled/expired, player swapped out)──> REFUND_PENDING
     * REFUND_PENDING ──RefundJob ok──> REFUNDED
     *                └──failed 5 times (backoff 1,2,4,8 min)──> REFUND_FAILED (manual review)
     */
    public enum Status { PENDING, SUCCESS, FAILED, REFUND_PENDING, REFUNDED, REFUND_FAILED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "booking_id", nullable = false, updatable = false)
    private Long bookingId;

    @Column(name = "participant_id", nullable = false, updatable = false)
    private Long participantId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Type type;

    @Column(nullable = false, updatable = false)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Column(name = "gateway_ref")
    private String gatewayRef;

    @Column(name = "failure_reason")
    private String failureReason;

    /** May be less than amount (50% refund under the cancellation policy). */
    @Column(name = "refund_amount")
    private BigDecimal refundAmount;

    @Column(name = "refund_attempts", nullable = false)
    private int refundAttempts;

    @Column(name = "next_refund_at")
    private Instant nextRefundAt;

    @Column(name = "refund_ref")
    private String refundRef;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Payment() { }

    public Payment(Long bookingId, Long participantId, Long userId, Type type, BigDecimal amount,
                   String idempotencyKey, Instant now) {
        this.bookingId = bookingId;
        this.participantId = participantId;
        this.userId = userId;
        this.type = type;
        this.amount = amount;
        this.idempotencyKey = idempotencyKey;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void markSuccess(String gatewayRef, Instant now) {
        requirePending();
        this.status = Status.SUCCESS;
        this.gatewayRef = gatewayRef;
        this.updatedAt = now;
    }

    public void markFailed(String reason, Instant now) {
        requirePending();
        this.status = Status.FAILED;
        this.failureReason = reason;
        this.updatedAt = now;
    }

    /** Money was taken but the booking is gone: must be refunded. */
    public void markRefundPending(String gatewayRef, Instant now) {
        requirePending();
        this.status = Status.REFUND_PENDING;
        this.gatewayRef = gatewayRef;
        this.refundAmount = amount;
        this.nextRefundAt = now;
        this.updatedAt = now;
    }

    public void markRefunded(String refundRef, Instant now) {
        requireStatus(Status.REFUND_PENDING);
        this.status = Status.REFUNDED;
        this.refundRef = refundRef;
        this.updatedAt = now;
    }

    /**
     * Exponential backoff: retry after 1, 2, 4, 8 minutes. A gateway that is down for a while
     * isn't hammered, and a short blip is retried quickly. Returns true if we gave up.
     */
    public boolean refundAttemptFailed(String reason, int maxAttempts, Instant now) {
        requireStatus(Status.REFUND_PENDING);
        this.refundAttempts++;
        this.failureReason = reason;
        this.updatedAt = now;
        if (refundAttempts >= maxAttempts) {
            this.status = Status.REFUND_FAILED;
            this.nextRefundAt = null;
            return true;
        }
        this.nextRefundAt = now.plusSeconds(60L << (refundAttempts - 1));
        return false;
    }

    private void requireStatus(Status expected) {
        if (status != expected) {
            throw new IllegalStateException("Payment " + id + " is " + status + ", expected " + expected);
        }
    }

    private void requirePending() {
        if (status != Status.PENDING) {
            throw new IllegalStateException("Payment " + id + " is already " + status);
        }
    }

    public Long getId() { return id; }
    public Long getBookingId() { return bookingId; }
    public Long getParticipantId() { return participantId; }
    public Long getUserId() { return userId; }
    public Type getType() { return type; }
    public BigDecimal getAmount() { return amount; }
    public Status getStatus() { return status; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getGatewayRef() { return gatewayRef; }
    public String getFailureReason() { return failureReason; }
    public Instant getCreatedAt() { return createdAt; }
    public BigDecimal getRefundAmount() { return refundAmount; }
    public int getRefundAttempts() { return refundAttempts; }
    public Instant getNextRefundAt() { return nextRefundAt; }
    public String getRefundRef() { return refundRef; }
}
