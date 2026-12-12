package com.turfslot.turf;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** Request/response shapes. Entities are never exposed directly in the API. */
public final class TurfDtos {

    private TurfDtos() { }

    public record TurfRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Size(max = 200) String location,
            @NotNull @DecimalMin("1.00") @Digits(integer = 8, fraction = 2) BigDecimal basePricePerHour) { }

    public record TurfResponse(Long id, String name, String location, BigDecimal basePricePerHour, boolean active) {
        public static TurfResponse from(Turf t) {
            return new TurfResponse(t.getId(), t.getName(), t.getLocation(), t.getBasePricePerHour(), t.isActive());
        }
    }
}
