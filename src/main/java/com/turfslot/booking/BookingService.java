package com.turfslot.booking;

import com.turfslot.audit.AuditService;
import com.turfslot.auth.AuthUser;
import com.turfslot.common.exception.ConflictException;
import com.turfslot.common.exception.NotFoundException;
import com.turfslot.notification.OutboxEvent;
import com.turfslot.notification.OutboxService;
import com.turfslot.payment.Payment;
import com.turfslot.payment.PaymentRepository;
import com.turfslot.slot.Slot;
import com.turfslot.slot.SlotRepository;
import com.turfslot.slot.SlotStatus;
import com.turfslot.turf.TurfService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;

@Service
public class BookingService {

    static final int MAX_ACTIVE_HOLDS_PER_CAPTAIN = 2;

    // No 0/O or 1/I: codes get read out over the phone
    private static final char[] CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final SecureRandom RNG = new SecureRandom();

    private final BookingRepository bookings;
    private final BookingParticipantRepository participants;
    private final PaymentRepository payments;
    private final SlotRepository slots;
    private final TurfService turfService;
    private final OutboxService outbox;
    private final AuditService audit;
    private final Clock clock;
    private final Duration holdDuration;

    public BookingService(BookingRepository bookings, BookingParticipantRepository participants,
                          PaymentRepository payments, SlotRepository slots, TurfService turfService,
                          OutboxService outbox, AuditService audit, Clock clock, @Value("${app.booking.hold-minutes}") long holdMinutes) {
        this.bookings = bookings;
        this.participants = participants;
        this.payments = payments;
        this.slots = slots;
        this.turfService = turfService;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
        this.holdDuration = Duration.ofMinutes(holdMinutes);
    }

    /**
     * Captain grabs a slot. Order matters:
     *  1. cheap validations (slot exists, in future, turf active, hold limit)
     *  2. atomic AVAILABLE -> HELD flip on the slot (the race is decided HERE)
     *  3. insert the booking + captain as first participant
     * If step 3 fails, the whole transaction rolls back and the slot goes back to AVAILABLE.
     */
    @Transactional
    public Booking hold(AuthUser captain, BookingDtos.HoldRequest req) {
        Slot slot = slots.findById(req.slotId())
                .orElseThrow(() -> new NotFoundException("Slot " + req.slotId() + " not found"));

        if (!slotStart(slot).isAfter(LocalDateTime.now(clock))) {
            throw new IllegalArgumentException("This slot has already started");
        }
        if (!turfService.get(slot.getTurfId()).isActive()) {
            throw new IllegalArgumentException("This turf is not accepting bookings");
        }
        if (req.minPlayers() > req.maxPlayers()) {
            throw new IllegalArgumentException("minPlayers cannot be more than maxPlayers");
        }
        // Anti-hoarding: stops one user holding every evening slot. Soft limit (two parallel
        // requests could both pass); Week 5 Redis rate limiter makes it strict.
        if (bookings.countByCaptainIdAndStatus(captain.id(), BookingStatus.HELD) >= MAX_ACTIVE_HOLDS_PER_CAPTAIN) {
            throw new ConflictException("You already have " + MAX_ACTIVE_HOLDS_PER_CAPTAIN
                    + " active holds. Complete or cancel one first.");
        }

        if (slots.transition(slot.getId(), SlotStatus.AVAILABLE, SlotStatus.HELD) == 0) {
            throw new ConflictException("Slot is no longer available");
        }

        Instant now = clock.instant();
        // 32^8 ≈ 10^12 codes: a collision is practically impossible, and the UNIQUE constraint
        // turns one into a 409 instead of two bookings sharing a code.
        Booking booking = bookings.save(new Booking(slot.getId(), captain.id(), slot.getPrice(),
                req.minPlayers(), req.maxPlayers(), now, now.plus(holdDuration), newInviteCode()));
        participants.save(new BookingParticipant(booking.getId(), captain.id(), booking.shareAmount(), now));
        audit.record(captain.id(), "BOOKING_HELD", AuditService.Entity.BOOKING, booking.getId(),
                "slot " + slot.getId() + ", total Rs " + slot.getPrice() + ", players " + req.minPlayers() + "-" + req.maxPlayers());
        return booking;
    }

    /** Teammate joins with the code the captain shared. */
    @Transactional
    public Booking join(AuthUser user, String inviteCode) {
        Long id = findIdByCode(inviteCode);
        // Lock so two people can't both take the last spot
        Booking booking = lockedGet(id);
        if (booking.getStatus() != BookingStatus.HELD || booking.isHoldExpired(clock.instant())) {
            throw new ConflictException("This booking is no longer open for joining");
        }
        if (participants.existsByBookingIdAndUserId(id, user.id())) {
            throw new ConflictException("You have already joined this booking");
        }
        if (activeCount(id) >= booking.getMaxPlayers()) {
            throw new ConflictException("Booking is full (" + booking.getMaxPlayers()
                    + " players). Join the waitlist instead.");
        }
        participants.save(new BookingParticipant(id, user.id(), booking.shareAmount(), clock.instant()));
        return booking;
    }

    /**
     * Captain cancels.
     *  HELD      -> everyone who paid gets 100% back.
     *  CONFIRMED -> CancellationPolicy decides 100% / 50% / 0% by time left before kick-off.
     */
    @Transactional
    public BookingDtos.CancelResult cancel(AuthUser user, Long bookingId) {
        Booking booking = lockedGet(bookingId);
        if (!booking.isCaptain(user.id())) {
            throw new AccessDeniedException("Only the captain can cancel this booking");
        }
        BookingStatus from = booking.getStatus();
        BigDecimal fraction;
        SlotStatus slotFrom;
        if (from == BookingStatus.HELD) {
            fraction = BigDecimal.ONE;
            slotFrom = SlotStatus.HELD;
        } else if (from == BookingStatus.CONFIRMED) {
            Slot slot = slots.findById(booking.getSlotId()).orElseThrow();
            Duration untilStart = Duration.between(LocalDateTime.now(clock), slotStart(slot));
            if (untilStart.isNegative() || untilStart.isZero()) {
                throw new ConflictException("The game has already started; it can't be cancelled");
            }
            fraction = CancellationPolicy.refundFraction(untilStart);
            slotFrom = SlotStatus.BOOKED;
        } else {
            throw new IllegalStateException("A " + from + " booking cannot be cancelled");
        }

        booking.transitionTo(BookingStatus.CANCELLED);
        audit.record(user.id(), "BOOKING_CANCELLED", AuditService.Entity.BOOKING, booking.getId(),
                "was " + from + ", refund fraction " + fraction);
        String pct = fraction.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%";
        notifyTeam(booking, OutboxEvent.Type.BOOKING_CANCELLED,
                "Booking #" + booking.getId() + " was cancelled by the captain. Refund: " + pct + " of what you paid.");
        closeAndRelease(booking, fraction, slotFrom);
        return new BookingDtos.CancelResult(booking.getId(), BookingStatus.CANCELLED, fraction);
    }

    /**
     * Called by HoldExpiryJob for one booking. Returns false if there was nothing to do
     * (someone confirmed or cancelled it between the job's query and now).
     */
    @Transactional
    public boolean expireIfOverdue(Long bookingId, Instant now) {
        Booking booking = lockedGet(bookingId);
        if (!booking.isHoldExpired(now)) {
            return false;
        }
        booking.transitionTo(BookingStatus.EXPIRED);
        audit.record(null, "BOOKING_EXPIRED", AuditService.Entity.BOOKING, booking.getId(), "hold ran out");
        notifyTeam(booking, OutboxEvent.Type.BOOKING_EXPIRED,
                "Booking #" + booking.getId() + " expired: not enough payments in time. Any amount paid will be refunded.");
        closeAndRelease(booking, BigDecimal.ONE, SlotStatus.HELD);
        return true;
    }

    /**
     * Called from PaymentTxService inside its transaction, with the booking already locked.
     * MANDATORY: fails fast if someone calls it without a transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void confirmFunded(Booking booking) {
        booking.transitionTo(BookingStatus.CONFIRMED);
        audit.record(null, "BOOKING_CONFIRMED", AuditService.Entity.BOOKING, booking.getId(), "fully funded");
        notifyTeam(booking, OutboxEvent.Type.BOOKING_CONFIRMED,
                "Game on! Booking #" + booking.getId() + " is confirmed.");
        if (slots.transition(booking.getSlotId(), SlotStatus.HELD, SlotStatus.BOOKED) == 0) {
            throw new IllegalStateException("Slot " + booking.getSlotId() + " was not HELD for booking " + booking.getId());
        }
    }

    /** Outbox rows are written in the caller's transaction: no "booking cancelled but nobody told" gap. */
    void notifyTeam(Booking booking, OutboxEvent.Type type, String message) {
        List<Long> userIds = participants.findByBookingIdAndStatusIn(booking.getId(), BookingParticipant.ACTIVE)
                .stream().map(BookingParticipant::getUserId).toList();
        outbox.recordForAll(type, userIds, booking.getId(), message);
    }

    /**
     * Must run AFTER the booking status change: these bulk updates flush the pending changes
     * first (flushAutomatically), so a @Version conflict aborts before anything else moves.
     * PENDING payments are left alone: when their gateway result arrives, finalize sees the
     * booking is no longer HELD and marks them REFUND_PENDING.
     */
    private void closeAndRelease(Booking booking, BigDecimal refundFraction, SlotStatus slotFrom) {
        if (refundFraction.signum() > 0) {
            payments.markSuccessfulAsRefundPending(booking.getId(), refundFraction, clock.instant());
        }
        if (slots.transition(booking.getSlotId(), slotFrom, SlotStatus.AVAILABLE) == 0) {
            // Should never happen. Fail loudly and roll back instead of leaving data inconsistent.
            throw new IllegalStateException("Slot " + booking.getSlotId() + " was not " + slotFrom
                    + " for booking " + booking.getId());
        }
    }

    @Transactional(readOnly = true)
    public BookingDtos.BookingDetails details(AuthUser user, Long bookingId) {
        Booking booking = get(bookingId);
        if (!participants.existsByBookingIdAndUserId(bookingId, user.id())) {
            // 404 not 403: don't reveal that booking IDs belonging to others exist
            throw new NotFoundException("Booking " + bookingId + " not found");
        }
        BigDecimal collected = payments.sumAmount(bookingId, EnumSet.of(Payment.Status.SUCCESS));
        List<BookingParticipant> people = participants.findByBookingIdOrderByJoinedAt(bookingId);
        return BookingDtos.BookingDetails.of(booking, collected, people);
    }

    @Transactional(readOnly = true)
    public List<Booking> myBookings(AuthUser user) {
        return bookings.findByCaptainIdOrderByCreatedAtDesc(user.id());
    }

    long activeCount(Long bookingId) {
        return participants.countByBookingIdAndStatusIn(bookingId, BookingParticipant.ACTIVE);
    }

    Long findIdByCode(String inviteCode) {
        return bookings.findByInviteCode(inviteCode.trim().toUpperCase())
                .orElseThrow(() -> new NotFoundException("Invalid invite code"))
                .getId();
    }

    private Booking get(Long id) {
        return bookings.findById(id).orElseThrow(() -> new NotFoundException("Booking " + id + " not found"));
    }

    Booking lockedGet(Long id) {
        return bookings.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Booking " + id + " not found"));
    }

    private static LocalDateTime slotStart(Slot slot) {
        return LocalDateTime.of(slot.getSlotDate(), slot.getStartTime());
    }

    private static String newInviteCode() {
        char[] c = new char[8];
        for (int i = 0; i < c.length; i++) c[i] = CODE_ALPHABET[RNG.nextInt(CODE_ALPHABET.length)];
        return new String(c);
    }
}
