package com.turfslot.slot;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Slot price from the turf's hourly rate.
 * Peak = Saturday/Sunday 18:00-22:00, charged at 1.3x. Priced minute by minute, so a
 * 17:30-18:30 slot is half normal, half peak. Pure function: easy to unit test and explain.
 */
public final class PricingPolicy {

    static final BigDecimal PEAK_MULTIPLIER = new BigDecimal("1.3");
    static final LocalTime PEAK_START = LocalTime.of(18, 0);
    static final LocalTime PEAK_END = LocalTime.of(22, 0);

    private PricingPolicy() { }

    public static BigDecimal price(BigDecimal hourlyRate, LocalDate date, LocalTime start, LocalTime end) {
        long total = java.time.Duration.between(start, end).toMinutes();
        long peak = isWeekend(date) ? overlapMinutes(start, end, PEAK_START, PEAK_END) : 0;
        BigDecimal perMinute = hourlyRate.divide(BigDecimal.valueOf(60), 10, RoundingMode.HALF_UP);
        BigDecimal normalPart = perMinute.multiply(BigDecimal.valueOf(total - peak));
        BigDecimal peakPart = perMinute.multiply(BigDecimal.valueOf(peak)).multiply(PEAK_MULTIPLIER);
        return normalPart.add(peakPart).setScale(2, RoundingMode.HALF_UP);
    }

    static boolean isWeekend(LocalDate d) {
        return d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    private static long overlapMinutes(LocalTime s1, LocalTime e1, LocalTime s2, LocalTime e2) {
        LocalTime s = s1.isAfter(s2) ? s1 : s2;
        LocalTime e = e1.isBefore(e2) ? e1 : e2;
        return e.isAfter(s) ? java.time.Duration.between(s, e).toMinutes() : 0;
    }
}
