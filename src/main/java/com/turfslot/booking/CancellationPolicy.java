package com.turfslot.booking;

import java.math.BigDecimal;
import java.time.Duration;

/**
 * Refund share when the captain cancels a CONFIRMED booking:
 *   24h or more before start -> 100%
 *   6h to 24h               -> 50%  (turf owner may not re-sell the slot)
 *   under 6h                -> 0%
 * Pure function: no Spring, no DB, trivially unit-tested at the boundaries.
 */
public final class CancellationPolicy {

    static final Duration FULL_REFUND_BEFORE = Duration.ofHours(24);
    static final Duration HALF_REFUND_BEFORE = Duration.ofHours(6);

    private CancellationPolicy() { }

    public static BigDecimal refundFraction(Duration timeUntilStart) {
        if (timeUntilStart.compareTo(FULL_REFUND_BEFORE) >= 0) return BigDecimal.ONE;
        if (timeUntilStart.compareTo(HALF_REFUND_BEFORE) >= 0) return new BigDecimal("0.50");
        return BigDecimal.ZERO;
    }
}
