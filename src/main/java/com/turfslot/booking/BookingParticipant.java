package com.turfslot.booking;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

@Entity
@Table(name = "booking_participants")
public class BookingParticipant {

    /**
     * JOINED ──pay──> PAID ──wants out of a CONFIRMED game──> DROP_REQUESTED ──replacement paid──> DROPPED
     *   │                                                         └──no replacement in time──> PAID again
     *   └──leaves before paying──> DROPPED
     * A replacement starts as JOINED with an offer deadline; missing it -> OFFER_EXPIRED.
     */
    public enum Status { JOINED, PAID, DROP_REQUESTED, DROPPED, OFFER_EXPIRED }

    /** Statuses that take up a spot in the team. */
    public static final Set<Status> ACTIVE = EnumSet.of(Status.JOINED, Status.PAID, Status.DROP_REQUESTED);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "booking_id", nullable = false, updatable = false)
    private Long bookingId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "share_amount", nullable = false, updatable = false)
    private BigDecimal shareAmount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.JOINED;

    @Column(name = "joined_at", nullable = false, updatable = false)
    private Instant joinedAt;

    @Column(name = "replaces_participant_id", updatable = false)
    private Long replacesParticipantId;

    @Column(name = "offer_expires_at")
    private Instant offerExpiresAt;

    protected BookingParticipant() { }

    public BookingParticipant(Long bookingId, Long userId, BigDecimal shareAmount, Instant joinedAt) {
        this.bookingId = bookingId;
        this.userId = userId;
        this.shareAmount = shareAmount;
        this.joinedAt = joinedAt;
    }

    /** A waitlisted player offered the spot of a paid player who wants out. */
    public static BookingParticipant replacement(Long bookingId, Long userId, BigDecimal amount, Long replacesId,
                                                 Instant now, Instant offerExpiresAt) {
        BookingParticipant p = new BookingParticipant(bookingId, userId, amount, now);
        p.replacesParticipantId = replacesId;
        p.offerExpiresAt = offerExpiresAt;
        return p;
    }

    public void markPaid() {
        require(Status.JOINED);
        status = Status.PAID;
        offerExpiresAt = null;
    }

    public void requestDrop() {
        require(Status.PAID);
        status = Status.DROP_REQUESTED;
    }

    public void withdrawDropRequest() {
        require(Status.DROP_REQUESTED);
        status = Status.PAID;
    }

    public void drop() {
        if (!ACTIVE.contains(status)) {
            throw new IllegalStateException("Participant " + id + " is already " + status);
        }
        status = Status.DROPPED;
    }

    public void expireOffer() {
        require(Status.JOINED);
        status = Status.OFFER_EXPIRED;
        offerExpiresAt = null;
    }

    public boolean isReplacement() { return replacesParticipantId != null; }

    public boolean hasOpenOffer(Instant now) {
        return status == Status.JOINED && isReplacement() && offerExpiresAt != null && now.isBefore(offerExpiresAt);
    }

    private void require(Status expected) {
        if (status != expected) {
            throw new IllegalStateException("Participant " + id + " is " + status + ", expected " + expected);
        }
    }

    public Long getId() { return id; }
    public Long getBookingId() { return bookingId; }
    public Long getUserId() { return userId; }
    public BigDecimal getShareAmount() { return shareAmount; }
    public Status getStatus() { return status; }
    public Instant getJoinedAt() { return joinedAt; }
    public Long getReplacesParticipantId() { return replacesParticipantId; }
    public Instant getOfferExpiresAt() { return offerExpiresAt; }
}
