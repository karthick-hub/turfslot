package com.turfslot.slot;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

@Entity
@Table(name = "slots")
public class Slot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "turf_id", nullable = false)
    private Long turfId;

    @Column(name = "slot_date", nullable = false)
    private LocalDate slotDate;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalTime endTime;

    @Column(nullable = false)
    private BigDecimal price;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SlotStatus status = SlotStatus.AVAILABLE;

    /**
     * Optimistic lock. Hibernate adds "WHERE version = ?" to every UPDATE.
     * If two requests change the same slot at once, the second one updates 0 rows
     * and gets ObjectOptimisticLockingFailureException -> mapped to 409 Conflict.
     * Week 2 booking logic depends on this.
     */
    @Version
    private Long version;

    protected Slot() { }

    public Slot(Long turfId, LocalDate slotDate, LocalTime startTime, LocalTime endTime, BigDecimal price) {
        this.turfId = turfId;
        this.slotDate = slotDate;
        this.startTime = startTime;
        this.endTime = endTime;
        this.price = price;
    }

    public void block() {
        if (status != SlotStatus.AVAILABLE) {
            throw new IllegalStateException("Only AVAILABLE slots can be blocked, current: " + status);
        }
        status = SlotStatus.BLOCKED;
    }

    public void unblock() {
        if (status != SlotStatus.BLOCKED) {
            throw new IllegalStateException("Slot is not blocked, current: " + status);
        }
        status = SlotStatus.AVAILABLE;
    }

    public Long getId() { return id; }
    public Long getTurfId() { return turfId; }
    public LocalDate getSlotDate() { return slotDate; }
    public LocalTime getStartTime() { return startTime; }
    public LocalTime getEndTime() { return endTime; }
    public BigDecimal getPrice() { return price; }
    public SlotStatus getStatus() { return status; }
    public Long getVersion() { return version; }
}
