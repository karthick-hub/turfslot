package com.turfslot.slot;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;

class PricingPolicyTest {

    // 2026-12-14 is a Monday, 2026-12-19 a Saturday, 2026-12-20 a Sunday. Rate ₹1200/hour = ₹20/minute.
    @ParameterizedTest(name = "{0} {1}-{2} -> {3}")
    @CsvSource({
            "2026-12-14, 18:00, 19:00, 1200.00",   // weekday evening: normal
            "2026-12-19, 18:00, 19:00, 1560.00",   // Saturday peak: 1.3x
            "2026-12-20, 21:00, 22:00, 1560.00",   // Sunday, last peak hour
            "2026-12-19, 06:00, 07:00, 1200.00",   // weekend morning: normal
            "2026-12-19, 17:30, 18:30, 1380.00",   // 30 normal (600) + 30 peak (780)
            "2026-12-19, 21:30, 23:00, 1980.00"    // 30 peak (780) + 60 normal (1200)
    })
    void prices(LocalDate date, LocalTime start, LocalTime end, String expected) {
        assertThat(PricingPolicy.price(new BigDecimal("1200"), date, start, end)).isEqualByComparingTo(expected);
    }
}
