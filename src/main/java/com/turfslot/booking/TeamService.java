package com.turfslot.booking;

import com.turfslot.audit.AuditService;
import com.turfslot.auth.AuthUser;
import com.turfslot.common.exception.ConflictException;
import com.turfslot.common.exception.NotFoundException;
import com.turfslot.notification.OutboxEvent;
import com.turfslot.notification.OutboxService;
import com.turfslot.payment.Payment;
import com.turfslot.payment.PaymentRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Team changes after the booking exists: waitlist, leaving, and swapping a paid player for a waitlisted one.
 *
 * Swap rule (the twist): once a game is CONFIRMED, a paid player can't just walk away with a refund,
 * because the turf is already paid for. They can leave only if someone from the waitlist takes their
 * spot and pays the same amount within 10 minutes. Then the leaver is refunded in full.
 *
 * Every method locks the booking row first (same lock as payments), so a swap can't interleave with a payment.
 */
@Service
public class TeamService {

    private final BookingService bookingService;
    private final BookingParticipantRepository participants;
    private final WaitlistRepository waitlist;
    private final PaymentRepository payments;
    private final OutboxService outbox;
    private final AuditService audit;
    private final Clock clock;
    private final Duration offerWindow;

    public TeamService(BookingService bookingService, BookingParticipantRepository participants,
                       WaitlistRepository waitlist, PaymentRepository payments, OutboxService outbox, AuditService audit, Clock clock,
                       @Value("${app.booking.swap-offer-minutes}") long offerMinutes) {
        this.bookingService = bookingService;
        this.participants = participants;
        this.waitlist = waitlist;
        this.payments = payments;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
        this.offerWindow = Duration.ofMinutes(offerMinutes);
    }

    public record WaitlistResult(Long bookingId, long position) { }

    @Transactional
    public WaitlistResult joinWaitlist(AuthUser user, String inviteCode) {
        Long id = bookingService.findIdByCode(inviteCode);
        Booking booking = bookingService.lockedGet(id);
        if (booking.getStatus() != BookingStatus.HELD && booking.getStatus() != BookingStatus.CONFIRMED) {
            throw new ConflictException("This booking is " + booking.getStatus());
        }
        if (participants.existsByBookingIdAndUserId(id, user.id())) {
            throw new ConflictException("You are already part of this booking");
        }
        if (waitlist.existsByBookingIdAndUserId(id, user.id())) {
            throw new ConflictException("You are already on the waitlist");
        }
        if (booking.getStatus() == BookingStatus.HELD && bookingService.activeCount(id) < booking.getMaxPlayers()) {
            throw new ConflictException("Spots are still open: join the booking directly");
        }
        waitlist.save(new WaitlistEntry(id, user.id(), clock.instant()));
        return new WaitlistResult(id, waitlist.countByBookingIdAndStatus(id, WaitlistEntry.Status.WAITING));
    }

    @Transactional
    public BookingDtos.LeaveResult leave(AuthUser user, Long bookingId) {
        Booking booking = bookingService.lockedGet(bookingId);
        BookingParticipant me = participants.findByBookingIdAndUserId(bookingId, user.id())
                .orElseThrow(() -> new NotFoundException("You are not part of booking " + bookingId));
        if (booking.isCaptain(user.id())) {
            throw new ConflictException("The captain can't leave; cancel the booking instead");
        }
        if (payments.existsByParticipantIdAndStatus(me.getId(), Payment.Status.PENDING)) {
            throw new ConflictException("Wait for your payment in progress to finish");
        }
        Instant now = clock.instant();
        audit.record(user.id(), "PARTICIPANT_LEAVE", AuditService.Entity.PARTICIPANT, me.getId(),
                "booking " + booking.getStatus() + ", participant " + me.getStatus());

        if (booking.getStatus() == BookingStatus.HELD
                && (me.getStatus() == BookingParticipant.Status.JOINED || me.getStatus() == BookingParticipant.Status.PAID)) {
            boolean paid = me.getStatus() == BookingParticipant.Status.PAID;
            me.drop();
            boolean promoted = promoteNext(booking, null, now);
            if (paid) {
                payments.markParticipantRefundPending(me.getId(), now);   // bulk update last (clears context)
            }
            return new BookingDtos.LeaveResult("LEFT", (paid ? "You left and will be refunded." : "You left.")
                    + (promoted ? " Your spot went to the next player on the waitlist." : ""));
        }

        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            if (me.hasOpenOffer(now)) {
                me.expireOffer();
                handOver(booking, me.getReplacesParticipantId(), now);
                return new BookingDtos.LeaveResult("OFFER_DECLINED", "You declined the spot.");
            }
            if (me.getStatus() == BookingParticipant.Status.DROP_REQUESTED) {
                throw new ConflictException("You already asked to leave; waiting for a replacement to pay");
            }
            if (me.getStatus() == BookingParticipant.Status.PAID) {
                if (!waitlist.existsByBookingIdAndStatus(bookingId, WaitlistEntry.Status.WAITING)) {
                    throw new ConflictException("The game is confirmed and nobody is on the waitlist to take your spot");
                }
                me.requestDrop();
                promoteNext(booking, me, now);
                return new BookingDtos.LeaveResult("SWAP_REQUESTED", "The next waitlisted player has "
                        + offerWindow.toMinutes() + " minutes to pay for your spot. You'll be refunded once they do.");
            }
        }
        throw new ConflictException("You can't leave this booking right now (booking " + booking.getStatus()
                + ", you are " + me.getStatus() + ")");
    }

    /** Called per expired offer by SwapOfferExpiryJob. Returns true if it changed something. */
    @Transactional
    public boolean expireOffer(Long participantId, Instant now) {
        BookingParticipant offer = participants.findById(participantId).orElseThrow();
        Booking booking = bookingService.lockedGet(offer.getBookingId());
        offer = participants.findById(participantId).orElseThrow();   // re-read under the lock
        if (offer.getStatus() != BookingParticipant.Status.JOINED || !offer.isReplacement()
                || offer.hasOpenOffer(now)) {
            return false;
        }
        if (payments.existsByParticipantIdAndStatus(offer.getId(), Payment.Status.PENDING)) {
            return false;   // they're paying right now; finalize will sort it out
        }
        offer.expireOffer();
        handOver(booking, offer.getReplacesParticipantId(), now);
        return true;
    }

    /** Offer lapsed or was declined: try the next waitlisted player; if none, the leaver stays in. */
    private void handOver(Booking booking, Long leaverId, Instant now) {
        BookingParticipant leaver = participants.findById(leaverId).orElseThrow();
        if (leaver.getStatus() != BookingParticipant.Status.DROP_REQUESTED) return;
        if (!promoteNext(booking, leaver, now)) {
            leaver.withdrawDropRequest();
            outbox.record(OutboxEvent.Type.SWAP_COMPLETED, leaver.getUserId(), booking.getId(),
                    "No replacement paid in time, so you're still in booking #" + booking.getId() + ".");
        }
    }

    /**
     * Moves the first WAITING player into the team.
     * leaver == null : a free spot (HELD booking) -> normal participant paying the normal share.
     * leaver != null : a swap offer -> pays exactly what the leaver paid, within the offer window.
     */
    private boolean promoteNext(Booking booking, BookingParticipant leaver, Instant now) {
        var next = waitlist.findFirstByBookingIdAndStatusOrderByCreatedAtAscIdAsc(booking.getId(), WaitlistEntry.Status.WAITING);
        if (next.isEmpty()) return false;
        WaitlistEntry entry = next.get();
        entry.promote();

        if (leaver == null) {
            participants.save(new BookingParticipant(booking.getId(), entry.getUserId(), booking.shareAmount(), now));
            outbox.record(OutboxEvent.Type.WAITLIST_PROMOTED, entry.getUserId(), booking.getId(),
                    "A spot opened in booking #" + booking.getId() + ". Pay ₹" + booking.shareAmount() + " to lock it in.");
        } else {
            BigDecimal amount = payments.sumSuccessfulForParticipant(leaver.getId());
            participants.save(BookingParticipant.replacement(booking.getId(), entry.getUserId(), amount,
                    leaver.getId(), now, now.plus(offerWindow)));
            outbox.record(OutboxEvent.Type.SWAP_OFFER, entry.getUserId(), booking.getId(),
                    "A spot is free in confirmed booking #" + booking.getId() + ". Pay ₹" + amount
                            + " within " + offerWindow.toMinutes() + " minutes to take it.");
        }
        return true;
    }
}
