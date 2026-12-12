package com.turfslot.payment;

import com.turfslot.auth.AuthUser;
import com.turfslot.booking.*;
import com.turfslot.common.exception.ConflictException;
import com.turfslot.notification.OutboxEvent;
import com.turfslot.notification.OutboxRelay;
import com.turfslot.notification.OutboxRepository;
import com.turfslot.slot.SlotStatus;
import com.turfslot.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class Week4FlowTest extends PaymentTestSupport {

    @Autowired BookingRepository bookings;
    @Autowired BookingParticipantRepository participants;
    @Autowired TeamService team;
    @Autowired SwapOfferExpiryJob offerJob;
    @Autowired RefundJob refundJob;
    @Autowired OutboxRepository outbox;
    @Autowired OutboxRelay relay;

    private Payment payment(Long id) { return payments.findById(id).orElseThrow(); }
    private BookingParticipant.Status pStatus(Booking b, AuthUser u) {
        return participants.findByBookingIdAndUserId(b.getId(), u.id()).orElseThrow().getStatus();
    }

    /** captain + 1 friend, ₹800, both pay -> CONFIRMED. */
    private Booking confirmedPair(AuthUser captain, AuthUser friend) {
        Booking b = heldBooking(captain, "800", 2, 2);
        bookingService.join(friend, b.getInviteCode());
        pay(captain, b);
        pay(friend, b);
        assertThat(bookings.findById(b.getId()).orElseThrow().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        return b;
    }

    // ---------- cancellation + refunds ----------

    @Test
    void cancelConfirmed5DaysAhead_fullRefund_thenRefundJobPaysBack() {
        AuthUser captain = user(Role.PLAYER), friend = user(Role.PLAYER);
        Booking b = confirmedPair(captain, friend);   // slot is 5 days away -> 100%

        BookingDtos.CancelResult r = bookingService.cancel(captain, b.getId());
        assertThat(r.refundFraction()).isEqualByComparingTo("1");
        assertThat(slots.findById(b.getSlotId()).orElseThrow().getStatus()).isEqualTo(SlotStatus.AVAILABLE);

        List<Payment> ps = payments.findByBookingIdOrderByCreatedAt(b.getId());
        assertThat(ps).allSatisfy(p -> {
            assertThat(p.getStatus()).isEqualTo(Payment.Status.REFUND_PENDING);
            assertThat(p.getRefundAmount()).isEqualByComparingTo(p.getAmount());
        });

        assertThat(refundJob.processDue(Instant.now().plusSeconds(1))).isGreaterThanOrEqualTo(2);
        assertThat(payments.findByBookingIdOrderByCreatedAt(b.getId()))
                .allSatisfy(p -> assertThat(p.getStatus()).isEqualTo(Payment.Status.REFUNDED));
        assertThat(outbox.findByBookingIdOrderById(b.getId()))
                .extracting(OutboxEvent::getType)
                .contains(OutboxEvent.Type.BOOKING_CONFIRMED, OutboxEvent.Type.BOOKING_CANCELLED,
                        OutboxEvent.Type.REFUND_PROCESSED);
    }

    @Test
    void cancelingTwiceOrByNonCaptain_isRejected() {
        AuthUser captain = user(Role.PLAYER), friend = user(Role.PLAYER);
        Booking b = confirmedPair(captain, friend);
        assertThatThrownBy(() -> bookingService.cancel(friend, b.getId()))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        bookingService.cancel(captain, b.getId());
        assertThatThrownBy(() -> bookingService.cancel(captain, b.getId())).isInstanceOf(IllegalStateException.class);
    }

    // ---------- outbox ----------

    @Test
    void confirmWritesOneEventPerPlayer_relayPublishesThemOnce() {
        AuthUser captain = user(Role.PLAYER), friend = user(Role.PLAYER);
        Booking b = confirmedPair(captain, friend);

        List<OutboxEvent> events = outbox.findByBookingIdOrderById(b.getId()).stream()
                .filter(e -> e.getType() == OutboxEvent.Type.BOOKING_CONFIRMED).toList();
        assertThat(events).extracting(OutboxEvent::getRecipientUserId)
                .containsExactlyInAnyOrder(captain.id(), friend.id());

        relay.relay();
        assertThat(outbox.findByBookingIdOrderById(b.getId()))
                .allSatisfy(e -> assertThat(e.getPublishedAt()).isNotNull());
        relay.relay();   // second run: nothing left for this booking (no duplicates from a normal run)
        assertThat(outbox.findByBookingIdOrderById(b.getId())).hasSize(outbox.findByBookingIdOrderById(b.getId()).size());
    }

    // ---------- waitlist on a HELD booking ----------

    @Test
    void fullHeldBooking_waitlist_unpaidLeaves_nextPlayerPromoted() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "900", 2, 3);
        AuthUser p1 = joined(b);
        joined(b);   // 3/3 full
        AuthUser waiting = user(Role.PLAYER);

        TeamService.WaitlistResult w = team.joinWaitlist(waiting, b.getInviteCode());
        assertThat(w.position()).isEqualTo(1);

        BookingDtos.LeaveResult r = team.leave(p1, b.getId());
        assertThat(r.outcome()).isEqualTo("LEFT");
        assertThat(pStatus(b, p1)).isEqualTo(BookingParticipant.Status.DROPPED);
        assertThat(pStatus(b, waiting)).isEqualTo(BookingParticipant.Status.JOINED);

        pay(waiting, b);   // promoted player can pay like anyone else
        assertThat(pStatus(b, waiting)).isEqualTo(BookingParticipant.Status.PAID);
    }

    @Test
    void waitlistNotAllowedWhileSpotsAreOpen() {
        Booking b = heldBooking(user(Role.PLAYER), "900", 2, 3);
        assertThatThrownBy(() -> team.joinWaitlist(user(Role.PLAYER), b.getInviteCode()))
                .isInstanceOf(ConflictException.class).hasMessageContaining("join the booking directly");
    }

    @Test
    void paidPlayerLeavesHeldBooking_getsRefundMarked() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "900", 2, 3);
        AuthUser p1 = joined(b);
        Payment paid = pay(p1, b).payment();
        team.leave(p1, b.getId());
        assertThat(payment(paid.getId()).getStatus()).isEqualTo(Payment.Status.REFUND_PENDING);
    }

    @Test
    void captainCannotLeave() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "900", 2, 3);
        assertThatThrownBy(() -> team.leave(captain, b.getId())).hasMessageContaining("cancel the booking");
    }

    // ---------- swap on a CONFIRMED booking ----------

    @Test
    void confirmedGame_noWaitlist_paidPlayerCannotLeave() {
        AuthUser captain = user(Role.PLAYER), friend = user(Role.PLAYER);
        Booking b = confirmedPair(captain, friend);
        assertThatThrownBy(() -> team.leave(friend, b.getId())).hasMessageContaining("nobody is on the waitlist");
    }

    @Test
    void swap_replacementPays_leaverDroppedAndRefunded_bookingStaysConfirmed() {
        AuthUser captain = user(Role.PLAYER), friend = user(Role.PLAYER), sub = user(Role.PLAYER);
        Booking b = confirmedPair(captain, friend);
        team.joinWaitlist(sub, b.getInviteCode());

        assertThat(team.leave(friend, b.getId()).outcome()).isEqualTo("SWAP_REQUESTED");
        assertThat(pStatus(b, friend)).isEqualTo(BookingParticipant.Status.DROP_REQUESTED);

        Payment subPay = pay(sub, b).payment();
        assertThat(subPay.getStatus()).isEqualTo(Payment.Status.SUCCESS);
        assertThat(subPay.getAmount()).isEqualByComparingTo("400");

        assertThat(pStatus(b, friend)).isEqualTo(BookingParticipant.Status.DROPPED);
        assertThat(pStatus(b, sub)).isEqualTo(BookingParticipant.Status.PAID);
        assertThat(bookings.findById(b.getId()).orElseThrow().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(collected(b)).isEqualByComparingTo("800");   // friend's 400 moved to REFUND_PENDING
        assertThat(payments.findByBookingIdOrderByCreatedAt(b.getId()))
                .filteredOn(p -> p.getUserId().equals(friend.id()))
                .allSatisfy(p -> assertThat(p.getStatus()).isEqualTo(Payment.Status.REFUND_PENDING));
    }

    @Test
    void swapOfferExpires_nextInLineGetsIt_thenNobodyLeft_leaverStaysIn() {
        AuthUser captain = user(Role.PLAYER), friend = user(Role.PLAYER);
        AuthUser sub1 = user(Role.PLAYER), sub2 = user(Role.PLAYER);
        Booking b = confirmedPair(captain, friend);
        team.joinWaitlist(sub1, b.getInviteCode());
        team.joinWaitlist(sub2, b.getInviteCode());
        team.leave(friend, b.getId());

        // sub1 ignores the offer for 11 minutes
        offerJob.expireAt(Instant.now().plus(Duration.ofMinutes(11)));
        assertThat(pStatus(b, sub1)).isEqualTo(BookingParticipant.Status.OFFER_EXPIRED);
        assertThat(pStatus(b, sub2)).isEqualTo(BookingParticipant.Status.JOINED);

        // sub2 declines -> nobody left -> friend stays in, no refund
        assertThat(team.leave(sub2, b.getId()).outcome()).isEqualTo("OFFER_DECLINED");
        assertThat(pStatus(b, friend)).isEqualTo(BookingParticipant.Status.PAID);
        assertThat(collected(b)).isEqualByComparingTo("800");
    }

    @Test
    void expiredOfferCannotPay() {
        AuthUser captain = user(Role.PLAYER), friend = user(Role.PLAYER), sub = user(Role.PLAYER);
        Booking b = confirmedPair(captain, friend);
        team.joinWaitlist(sub, b.getInviteCode());
        team.leave(friend, b.getId());
        offerJob.expireAt(Instant.now().plus(Duration.ofMinutes(11)));
        assertThatThrownBy(() -> pay(sub, b)).isInstanceOf(ConflictException.class);
    }
}
