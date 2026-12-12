package com.turfslot.booking;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "waitlist_entries")
public class WaitlistEntry {

    public enum Status { WAITING, PROMOTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "booking_id", nullable = false, updatable = false)
    private Long bookingId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.WAITING;

    /** First come, first served: position = order of created_at. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected WaitlistEntry() { }

    public WaitlistEntry(Long bookingId, Long userId, Instant now) {
        this.bookingId = bookingId;
        this.userId = userId;
        this.createdAt = now;
    }

    public void promote() {
        if (status != Status.WAITING) throw new IllegalStateException("Waitlist entry " + id + " is " + status);
        status = Status.PROMOTED;
    }

    public Long getId() { return id; }
    public Long getBookingId() { return bookingId; }
    public Long getUserId() { return userId; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
