package com.turfslot.notification;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    public enum Type {
        BOOKING_CONFIRMED, BOOKING_EXPIRED, BOOKING_CANCELLED, REFUND_PROCESSED, REFUND_FAILED,
        WAITLIST_PROMOTED, SWAP_OFFER, SWAP_COMPLETED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, updatable = false)
    private Type type;

    @Column(name = "recipient_user_id", nullable = false, updatable = false)
    private Long recipientUserId;

    @Column(name = "booking_id", updatable = false)
    private Long bookingId;

    @Column(nullable = false, updatable = false)
    private String message;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(nullable = false)
    private int attempts;

    protected OutboxEvent() { }

    public OutboxEvent(Type type, Long recipientUserId, Long bookingId, String message, Instant now) {
        this.type = type;
        this.recipientUserId = recipientUserId;
        this.bookingId = bookingId;
        this.message = message.length() > 500 ? message.substring(0, 500) : message;
        this.createdAt = now;
    }

    public void markPublished(Instant now) { this.publishedAt = now; }
    public void recordFailedAttempt() { this.attempts++; }

    public Long getId() { return id; }
    public Type getType() { return type; }
    public Long getRecipientUserId() { return recipientUserId; }
    public Long getBookingId() { return bookingId; }
    public String getMessage() { return message; }
    public Instant getPublishedAt() { return publishedAt; }
    public int getAttempts() { return attempts; }
}
