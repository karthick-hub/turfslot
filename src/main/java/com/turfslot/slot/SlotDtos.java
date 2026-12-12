package com.turfslot.slot;

import jakarta.validation.constraints.FutureOrPresent;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

public final class SlotDtos {

    private SlotDtos() { }

    /** price is optional: if missing, computed from the turf's hourly rate. */
    public record SlotRequest(
            @NotNull @FutureOrPresent LocalDate date,
            @NotNull LocalTime startTime,
            @NotNull LocalTime endTime,
            BigDecimal price) { }

    public record SlotResponse(Long id, Long turfId, LocalDate date, LocalTime startTime, LocalTime endTime,
                               BigDecimal price, SlotStatus status) {
        public static SlotResponse from(Slot s) {
            return new SlotResponse(s.getId(), s.getTurfId(), s.getSlotDate(), s.getStartTime(), s.getEndTime(),
                    s.getPrice(), s.getStatus());
        }
    }
}
