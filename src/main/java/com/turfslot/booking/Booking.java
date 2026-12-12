package com.turfslot.booking;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "bookings")
public class Booking {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "slot_id", nullable = false, updatable = false)
    private Long slotId;

    @Column(name = "captain_id", nullable = false, updatable = false)
    private Long captainId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BookingStatus status = BookingStatus.HELD;

    @Column(name = "total_amount", nullable = false, updatable = false)
    private BigDecimal totalAmount;

    @Column(name = "min_players", nullable = false)
    private int minPlayers;

    @Column(name = "max_players", nullable = false)
    private int maxPlayers;

    @Column(name = "hold_expires_at", nullable = false)
    private Instant holdExpiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Shared on WhatsApp so teammates can join. */
    @Column(name = "invite_code", updatable = false, unique = true)
    private String inviteCode;

    /** Expiry job and Week-3 confirm can race on the same booking; @Version makes one of them lose cleanly. */
    @Version
    private Long version;

    protected Booking() { }

    public Booking(Long slotId, Long captainId, BigDecimal totalAmount, int minPlayers, int maxPlayers,
                   Instant now, Instant holdExpiresAt, String inviteCode) {
        this.inviteCode = inviteCode;
        this.slotId = slotId;
        this.captainId = captainId;
        this.totalAmount = totalAmount;
        this.minPlayers = minPlayers;
        this.maxPlayers = maxPlayers;
        this.createdAt = now;
        this.holdExpiresAt = holdExpiresAt;
    }

    /** The only way to change status. Invalid moves throw -> GlobalExceptionHandler returns 409. */
    public void transitionTo(BookingStatus target) {
        if (!status.canTransitionTo(target)) {
            throw new IllegalStateException("Booking " + id + " cannot move from " + status + " to " + target);
        }
        this.status = target;
    }

    public boolean isHoldExpired(Instant now) {
        return status == BookingStatus.HELD && !now.isBefore(holdExpiresAt);
    }

    public boolean isCaptain(Long userId) { return captainId.equals(userId); }

    public Long getId() { return id; }
    public Long getSlotId() { return slotId; }
    public Long getCaptainId() { return captainId; }
    public BookingStatus getStatus() { return status; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public int getMinPlayers() { return minPlayers; }
    public int getMaxPlayers() { return maxPlayers; }
    public Instant getHoldExpiresAt() { return holdExpiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public String getInviteCode() { return inviteCode; }

    /** Per-head share, rounded UP to the paisa so maxPlayers x share always covers the total. */
    public BigDecimal shareAmount() {
        return totalAmount.divide(BigDecimal.valueOf(maxPlayers), 2, java.math.RoundingMode.CEILING);
    }
}
