package com.turfslot.booking;

import java.util.EnumSet;
import java.util.Set;

/**
 * Booking state machine. The allowed transitions live in ONE place, so no service
 * can accidentally move a booking from EXPIRED back to CONFIRMED.
 *
 *   HELD ──(enough players paid, Week 3)──> CONFIRMED ──(match over)──> COMPLETED
 *    │ │                                       │
 *    │ └──(15-min hold ran out)──> EXPIRED     └──(cancel, Week 4 refund policy)──> CANCELLED
 *    └──(captain cancels)──> CANCELLED
 *
 * HELD also means "collecting payments": the slot is reserved while players pay their share.
 */
public enum BookingStatus {
    HELD, CONFIRMED, COMPLETED, EXPIRED, CANCELLED;

    private Set<BookingStatus> next;

    static {
        HELD.next = EnumSet.of(CONFIRMED, EXPIRED, CANCELLED);
        CONFIRMED.next = EnumSet.of(COMPLETED, CANCELLED);
        COMPLETED.next = EnumSet.noneOf(BookingStatus.class);
        EXPIRED.next = EnumSet.noneOf(BookingStatus.class);
        CANCELLED.next = EnumSet.noneOf(BookingStatus.class);
    }

    public boolean canTransitionTo(BookingStatus target) {
        return next.contains(target);
    }

    public boolean isTerminal() {
        return next.isEmpty();
    }
}
