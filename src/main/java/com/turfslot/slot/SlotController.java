package com.turfslot.slot;

import com.turfslot.auth.AuthUser;
import com.turfslot.slot.SlotDtos.SlotRequest;
import com.turfslot.slot.SlotDtos.SlotResponse;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/turfs/{turfId}/slots")
public class SlotController {

    private final SlotService service;

    public SlotController(SlotService service) {
        this.service = service;
    }

    @GetMapping
    public List<SlotResponse> list(@PathVariable Long turfId,
                                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.listForDate(turfId, date).stream().map(SlotResponse::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('TURF_OWNER')")
    public SlotResponse create(@AuthenticationPrincipal AuthUser user, @PathVariable Long turfId,
                               @Valid @RequestBody SlotRequest req) {
        return SlotResponse.from(service.create(user, turfId, req));
    }

    @PostMapping("/{slotId}/block")
    @PreAuthorize("hasRole('TURF_OWNER')")
    public SlotResponse block(@AuthenticationPrincipal AuthUser user, @PathVariable Long turfId, @PathVariable Long slotId) {
        return SlotResponse.from(service.block(user, turfId, slotId));
    }

    @PostMapping("/{slotId}/unblock")
    @PreAuthorize("hasRole('TURF_OWNER')")
    public SlotResponse unblock(@AuthenticationPrincipal AuthUser user, @PathVariable Long turfId, @PathVariable Long slotId) {
        return SlotResponse.from(service.unblock(user, turfId, slotId));
    }
}
