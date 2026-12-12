package com.turfslot.payment;

import com.turfslot.auth.AuthUser;
import com.turfslot.booking.Booking;
import com.turfslot.booking.BookingRepository;
import com.turfslot.booking.BookingStatus;
import com.turfslot.common.exception.ConflictException;
import com.turfslot.common.exception.NotFoundException;
import com.turfslot.slot.SlotStatus;
import com.turfslot.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class SplitPaymentTest extends PaymentTestSupport {

    @Autowired BookingRepository bookings;

    private BookingStatus status(Booking b) {
        return bookings.findById(b.getId()).orElseThrow().getStatus();
    }

    private SlotStatus slotStatus(Booking b) {
        return slots.findById(b.getSlotId()).orElseThrow().getStatus();
    }

    @Test
    void everyonePays_bookingConfirms_slotBooked() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "900", 2, 3);   // share = 300
        AuthUser p1 = joined(b), p2 = joined(b);

        assertThat(pay(captain, b).payment().getAmount()).isEqualByComparingTo("300");
        pay(p1, b);
        assertThat(status(b)).isEqualTo(BookingStatus.HELD);   // 600 of 900: not yet

        PaymentService.PayResult last = pay(p2, b);
        assertThat(last.payment().getStatus()).isEqualTo(Payment.Status.SUCCESS);
        assertThat(status(b)).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(slotStatus(b)).isEqualTo(SlotStatus.BOOKED);
        assertThat(collected(b)).isEqualByComparingTo("900");
    }

    @Test
    void unevenSplit_lastPayerPaysOnlyRemainder_neverOvercollects() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "1000", 2, 3);   // 1000/3 -> share 333.34 (rounded up)
        AuthUser p1 = joined(b), p2 = joined(b);

        assertThat(pay(captain, b).payment().getAmount()).isEqualByComparingTo("333.34");
        assertThat(pay(p1, b).payment().getAmount()).isEqualByComparingTo("333.34");
        assertThat(pay(p2, b).payment().getAmount()).isEqualByComparingTo("333.32");   // only what's left
        assertThat(collected(b)).isEqualByComparingTo("1000.00");
        assertThat(status(b)).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void captainCoversRemainder_onlyAfterMinPlayersPaid() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "1000", 2, 4);   // share 250
        AuthUser p1 = joined(b);
        joined(b);   // joins but never pays

        pay(captain, b);
        assertThatThrownBy(() -> paymentService.pay(captain, b.getId(), Payment.Type.COVER, "cover-key-1"))
                .isInstanceOf(ConflictException.class).hasMessageContaining("after 2 players");

        pay(p1, b);
        PaymentService.PayResult cover = paymentService.pay(captain, b.getId(), Payment.Type.COVER, "cover-key-2");
        assertThat(cover.payment().getAmount()).isEqualByComparingTo("500");
        assertThat(status(b)).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void nonCaptainCannotCover_nonParticipantCannotPay() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);
        AuthUser p1 = joined(b);
        assertThatThrownBy(() -> paymentService.pay(p1, b.getId(), Payment.Type.COVER, "k-cover-x"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> pay(user(Role.PLAYER), b)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void cannotPayShareTwice() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);
        pay(captain, b);
        assertThatThrownBy(() -> pay(captain, b)).isInstanceOf(ConflictException.class).hasMessageContaining("already paid");
    }

    // ---------- idempotency ----------

    @Test
    void sameKeyTwice_samePayment_chargedOnce() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);

        PaymentService.PayResult first = paymentService.pay(captain, b.getId(), Payment.Type.SHARE, "double-tap-key");
        PaymentService.PayResult second = paymentService.pay(captain, b.getId(), Payment.Type.SHARE, "double-tap-key");

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(second.payment().getId()).isEqualTo(first.payment().getId());
        assertThat(payments.findByBookingIdOrderByCreatedAt(b.getId())).hasSize(1);
    }

    @Test
    void sameKeyForDifferentBooking_isRejected() {
        AuthUser captain = user(Role.PLAYER);
        Booking b1 = heldBooking(captain, "800", 2, 4);
        Booking b2 = heldBooking(captain, "800", 2, 4);
        paymentService.pay(captain, b1.getId(), Payment.Type.SHARE, "reused-key-1");
        assertThatThrownBy(() -> paymentService.pay(captain, b2.getId(), Payment.Type.SHARE, "reused-key-1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tenConcurrentRequestsSameKey_exactlyOnePaymentRow() throws Exception {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);
        List<Callable<PaymentService.PayResult>> calls = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            calls.add(() -> paymentService.pay(captain, b.getId(), Payment.Type.SHARE, "storm-key-123"));
        }
        ExecutorService pool = Executors.newFixedThreadPool(10);
        List<Future<PaymentService.PayResult>> results = pool.invokeAll(calls);
        pool.shutdown();

        long fresh = 0;
        for (Future<PaymentService.PayResult> f : results) {
            if (!f.get().replayed()) fresh++;
        }
        assertThat(fresh).isEqualTo(1);
        assertThat(payments.findByBookingIdOrderByCreatedAt(b.getId())).hasSize(1);
    }

    // ---------- races on money ----------

    @Test
    void lastShareAndCaptainCoverAtSameTime_totalNeverExceedsPrice() throws Exception {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "1000", 2, 4);   // share 250
        AuthUser p1 = joined(b), p2 = joined(b);
        pay(captain, b);
        pay(p1, b);   // 500 collected, 2 paid -> cover allowed

        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger conflicts = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Runnable share = () -> race(go, conflicts, () -> pay(p2, b));
        Runnable cover = () -> race(go, conflicts,
                () -> paymentService.pay(captain, b.getId(), Payment.Type.COVER, "race-cover-key"));
        pool.submit(share);
        pool.submit(cover);
        go.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

        assertThat(collected(b)).isEqualByComparingTo("1000");
        assertThat(status(b)).isEqualTo(BookingStatus.CONFIRMED);
    }

    private static void race(CountDownLatch go, AtomicInteger conflicts, Runnable r) {
        try {
            go.await();
            r.run();
        } catch (ConflictException e) {
            conflicts.incrementAndGet();   // loser saw "fully funded": correct
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------- expiry / cancel ----------

    @Test
    void paymentAfterExpiry_isRejected_andPaidMoneyMarkedForRefund() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);
        AuthUser p1 = joined(b);
        Payment paid = pay(captain, b).payment();

        bookingService.expireIfOverdue(b.getId(), Instant.now().plus(Duration.ofMinutes(16)));

        assertThat(payments.findById(paid.getId()).orElseThrow().getStatus()).isEqualTo(Payment.Status.REFUND_PENDING);
        assertThatThrownBy(() -> pay(p1, b)).isInstanceOf(ConflictException.class);
        assertThat(slotStatus(b)).isEqualTo(SlotStatus.AVAILABLE);
    }

    @Test
    void gatewaySucceedsAfterBookingExpired_paymentGoesToRefundPending() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);
        // Step 1 done, gateway "still working"...
        Payment pending = paymentTx.reserve(captain, b.getId(), Payment.Type.SHARE, "slow-gateway-key").payment();
        // ...hold expires meanwhile...
        bookingService.expireIfOverdue(b.getId(), Instant.now().plus(Duration.ofMinutes(16)));
        // ...gateway finally answers OK.
        Payment result = paymentTx.finalizePayment(pending.getId(), PaymentGateway.GatewayResult.ok("late_ref"));

        assertThat(result.getStatus()).isEqualTo(Payment.Status.REFUND_PENDING);
        assertThat(status(b)).isEqualTo(BookingStatus.EXPIRED);
    }

    @Test
    void finalizeIsIdempotent() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);
        Payment pending = paymentTx.reserve(captain, b.getId(), Payment.Type.SHARE, "webhook-twice").payment();
        paymentTx.finalizePayment(pending.getId(), PaymentGateway.GatewayResult.ok("ref1"));
        Payment again = paymentTx.finalizePayment(pending.getId(), PaymentGateway.GatewayResult.declined("late dup"));
        assertThat(again.getStatus()).isEqualTo(Payment.Status.SUCCESS);   // first result wins
    }

    // ---------- join ----------

    @Test
    void joinRules() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "600", 2, 3);
        AuthUser p1 = joined(b);
        joined(b);   // now 3/3

        assertThatThrownBy(() -> bookingService.join(p1, b.getInviteCode())).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> joined(b)).isInstanceOf(ConflictException.class).hasMessageContaining("full");
        assertThatThrownBy(() -> bookingService.join(user(Role.PLAYER), "NOPE1234")).isInstanceOf(NotFoundException.class);
        // codes are case-insensitive for humans typing them
        Booking other = heldBooking(user(Role.PLAYER), "600", 2, 3);
        bookingService.join(user(Role.PLAYER), other.getInviteCode().toLowerCase());
    }
}
