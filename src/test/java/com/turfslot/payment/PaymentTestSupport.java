package com.turfslot.payment;

import com.turfslot.auth.AuthUser;
import com.turfslot.booking.Booking;
import com.turfslot.booking.BookingDtos;
import com.turfslot.booking.BookingService;
import com.turfslot.slot.Slot;
import com.turfslot.slot.SlotRepository;
import com.turfslot.turf.Turf;
import com.turfslot.turf.TurfRepository;
import com.turfslot.user.Role;
import com.turfslot.user.User;
import com.turfslot.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;

/** Shared fixtures for payment tests. */
abstract class PaymentTestSupport {

    private static final AtomicLong PHONE = new AtomicLong(6_000_000_000L);
    private static final AtomicInteger HOUR = new AtomicInteger(0);

    @Autowired BookingService bookingService;
    @Autowired PaymentService paymentService;
    @Autowired PaymentTxService paymentTx;
    @Autowired PaymentRepository payments;
    @Autowired SlotRepository slots;
    @Autowired TurfRepository turfs;
    @Autowired UserRepository users;

    AuthUser user(Role role) {
        User u = users.save(new User("U", String.valueOf(PHONE.incrementAndGet()), "x", role));
        return new AuthUser(u.getId(), role);
    }

    /** New turf + slot priced at `price`, held by `captain`. Each call uses a fresh turf so slots never clash. */
    Booking heldBooking(AuthUser captain, String price, int min, int max) {
        AuthUser owner = user(Role.TURF_OWNER);
        Turf turf = turfs.save(new Turf(owner.id(), "T", "CBE", new BigDecimal(price)));
        LocalTime start = LocalTime.of(6 + HOUR.getAndIncrement() % 12, 0);
        Slot slot = slots.save(new Slot(turf.getId(), LocalDate.now().plusDays(5), start, start.plusHours(1),
                new BigDecimal(price)));
        return bookingService.hold(captain, new BookingDtos.HoldRequest(slot.getId(), min, max));
    }

    AuthUser joined(Booking b) {
        AuthUser p = user(Role.PLAYER);
        bookingService.join(p, b.getInviteCode());
        return p;
    }

    PaymentService.PayResult pay(AuthUser u, Booking b) {
        return paymentService.pay(u, b.getId(), Payment.Type.SHARE, UUID.randomUUID().toString());
    }

    BigDecimal collected(Booking b) {
        return payments.sumAmount(b.getId(), java.util.EnumSet.of(Payment.Status.SUCCESS));
    }
}
