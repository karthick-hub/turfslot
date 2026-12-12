package com.turfslot.slot;

import com.turfslot.auth.AuthUser;
import com.turfslot.common.exception.ConflictException;
import com.turfslot.common.exception.NotFoundException;
import com.turfslot.turf.Turf;
import com.turfslot.turf.TurfService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

@Service
public class SlotService {

    private static final Duration MIN_SLOT = Duration.ofMinutes(30);
    private static final Duration MAX_SLOT = Duration.ofHours(4);

    private final SlotRepository slots;
    private final TurfService turfService;

    public SlotService(SlotRepository slots, TurfService turfService) {
        this.slots = slots;
        this.turfService = turfService;
    }

    @Transactional
    public Slot create(AuthUser owner, Long turfId, SlotDtos.SlotRequest req) {
        Turf turf = turfService.getOwned(owner, turfId);
        if (!turf.isActive()) {
            throw new IllegalArgumentException("Cannot add slots to an inactive turf");
        }

        Duration length = Duration.between(req.startTime(), req.endTime());
        if (length.isNegative() || length.compareTo(MIN_SLOT) < 0 || length.compareTo(MAX_SLOT) > 0) {
            throw new IllegalArgumentException("Slot must be between 30 minutes and 4 hours, and end after it starts");
        }

        // App-level check gives a friendly message. Not race-proof on its own:
        // the UNIQUE(turf_id, slot_date, start_time) constraint is the real guard for identical starts.
        if (slots.existsOverlapping(turfId, req.date(), req.startTime(), req.endTime())) {
            throw new ConflictException("Slot overlaps an existing slot on this turf");
        }

        BigDecimal price = req.price() != null ? req.price()
                : PricingPolicy.price(turf.getBasePricePerHour(), req.date(), req.startTime(), req.endTime());
        if (price.signum() <= 0) {
            throw new IllegalArgumentException("Price must be positive");
        }
        return slots.save(new Slot(turfId, req.date(), req.startTime(), req.endTime(), price));
    }

    @Transactional(readOnly = true)
    public List<Slot> listForDate(Long turfId, LocalDate date) {
        turfService.get(turfId);   // 404 if turf does not exist
        return slots.findByTurfIdAndSlotDateOrderByStartTime(turfId, date);
    }

    @Transactional
    public Slot block(AuthUser owner, Long turfId, Long slotId) {
        Slot slot = getOwnedSlot(owner, turfId, slotId);
        slot.block();
        return slot;
    }

    @Transactional
    public Slot unblock(AuthUser owner, Long turfId, Long slotId) {
        Slot slot = getOwnedSlot(owner, turfId, slotId);
        slot.unblock();
        return slot;
    }

    private Slot getOwnedSlot(AuthUser owner, Long turfId, Long slotId) {
        turfService.getOwned(owner, turfId);
        Slot slot = slots.findById(slotId).orElseThrow(() -> new NotFoundException("Slot " + slotId + " not found"));
        if (!slot.getTurfId().equals(turfId)) {
            // Prevents /turfs/1/slots/99 touching a slot that belongs to turf 2 (IDOR)
            throw new NotFoundException("Slot " + slotId + " not found");
        }
        return slot;
    }
}
