package com.turfslot.booking;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Pure unit test: no Spring, runs in milliseconds. */
class BookingStatusTest {

    @ParameterizedTest(name = "{0} -> {1} allowed={2}")
    @CsvSource({
            "HELD, CONFIRMED, true",
            "HELD, EXPIRED, true",
            "HELD, CANCELLED, true",
            "HELD, COMPLETED, false",
            "CONFIRMED, COMPLETED, true",
            "CONFIRMED, CANCELLED, true",
            "CONFIRMED, HELD, false",
            "EXPIRED, CONFIRMED, false",
            "EXPIRED, HELD, false",
            "CANCELLED, HELD, false",
            "COMPLETED, CANCELLED, false"
    })
    void transitions(BookingStatus from, BookingStatus to, boolean allowed) {
        assertThat(from.canTransitionTo(to)).isEqualTo(allowed);
    }

    @Test
    void terminalStates() {
        assertThat(BookingStatus.EXPIRED.isTerminal()).isTrue();
        assertThat(BookingStatus.CANCELLED.isTerminal()).isTrue();
        assertThat(BookingStatus.COMPLETED.isTerminal()).isTrue();
        assertThat(BookingStatus.HELD.isTerminal()).isFalse();
    }

    @Test
    void entityRejectsInvalidTransition() {
        Instant now = Instant.parse("2026-12-12T10:00:00Z");
        Booking b = new Booking(1L, 1L, new BigDecimal("1200"), 10, 12, now, now.plusSeconds(900), "ABC");
        b.transitionTo(BookingStatus.EXPIRED);
        assertThatThrownBy(() -> b.transitionTo(BookingStatus.CONFIRMED))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void holdExpiryBoundary() {
        Instant now = Instant.parse("2026-12-12T10:00:00Z");
        Booking b = new Booking(1L, 1L, new BigDecimal("1200"), 10, 12, now, now.plusSeconds(900), "ABC");
        assertThat(b.isHoldExpired(now.plusSeconds(899))).isFalse();
        assertThat(b.isHoldExpired(now.plusSeconds(900))).isTrue();
    }
}
