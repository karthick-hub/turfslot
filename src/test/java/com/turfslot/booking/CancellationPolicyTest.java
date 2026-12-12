package com.turfslot.booking;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class CancellationPolicyTest {

    @ParameterizedTest(name = "{0} minutes before -> {1}")
    @CsvSource({
            "4320, 1",      // 3 days
            "1440, 1",      // exactly 24h: full refund (boundary belongs to the better tier)
            "1439, 0.50",   // 23h59m
            "360, 0.50",    // exactly 6h
            "359, 0",       // 5h59m
            "1, 0"
    })
    void tiers(long minutes, String expected) {
        assertThat(CancellationPolicy.refundFraction(Duration.ofMinutes(minutes)))
                .isEqualByComparingTo(new BigDecimal(expected));
    }
}
