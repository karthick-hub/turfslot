package com.turfslot.booking;

import com.turfslot.auth.AuthUser;
import com.turfslot.common.exception.ConflictException;
import com.turfslot.slot.Slot;
import com.turfslot.slot.SlotRepository;
import com.turfslot.slot.SlotStatus;
import com.turfslot.turf.Turf;
import com.turfslot.turf.TurfRepository;
import com.turfslot.user.Role;
import com.turfslot.user.User;
import com.turfslot.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The test interviewers care about: N captains hit "Book" on the same slot at the same instant.
 * NOT @Transactional on purpose: each thread needs its own real transaction, like real requests.
 */
@SpringBootTest
class BookingConcurrencyTest {

    private static final AtomicLong PHONE = new AtomicLong(8_000_000_000L);

    @Autowired BookingService bookingService;
    @Autowired HoldExpiryJob expiryJob;
    @Autowired BookingRepository bookings;
    @Autowired SlotRepository slots;
    @Autowired TurfRepository turfs;
    @Autowired UserRepository users;

    private AuthUser newUser(Role role) {
        User u = users.save(new User("U", String.valueOf(PHONE.incrementAndGet()), "x", role));
        return new AuthUser(u.getId(), role);
    }

    private Slot newSlot(LocalTime start) {
        AuthUser owner = newUser(Role.TURF_OWNER);
        Turf turf = turfs.save(new Turf(owner.id(), "T", "CBE", new BigDecimal("1200")));
        return slots.save(new Slot(turf.getId(), LocalDate.now().plusDays(2), start, start.plusHours(1),
                new BigDecimal("1200")));
    }

    @Test
    void twentyCaptainsSameSlot_exactlyOneWins() throws Exception {
        Slot slot = newSlot(LocalTime.of(18, 0));
        int threads = 20;
        List<AuthUser> captains = new ArrayList<>();
        for (int i = 0; i < threads; i++) captains.add(newUser(Role.PLAYER));

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Throwable> unexpected = new CopyOnWriteArrayList<>();

        for (AuthUser captain : captains) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();   // all threads released at the same instant
                    bookingService.hold(captain, new BookingDtos.HoldRequest(slot.getId(), 10, 12));
                    wins.incrementAndGet();
                } catch (ConflictException e) {
                    conflicts.incrementAndGet();
                } catch (Throwable t) {
                    unexpected.add(t);
                }
            });
        }
        ready.await();
        go.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

        assertThat(unexpected).isEmpty();
        assertThat(wins.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(threads - 1);
        assertThat(slots.findById(slot.getId()).orElseThrow().getStatus()).isEqualTo(SlotStatus.HELD);
        assertThat(bookings.findAll().stream().filter(b -> b.getSlotId().equals(slot.getId())).count()).isEqualTo(1);
    }

    @Test
    void expiredHoldReleasesSlot_andSomeoneElseCanBook() {
        Slot slot = newSlot(LocalTime.of(20, 0));
        Booking b = bookingService.hold(newUser(Role.PLAYER), new BookingDtos.HoldRequest(slot.getId(), 10, 12));

        // 14 minutes later: still held
        expiryJob.expireAt(Instant.now().plus(Duration.ofMinutes(14)));
        assertThat(bookings.findById(b.getId()).orElseThrow().getStatus()).isEqualTo(BookingStatus.HELD);

        // 16 minutes later: expired, slot free again
        expiryJob.expireAt(Instant.now().plus(Duration.ofMinutes(16)));
        assertThat(bookings.findById(b.getId()).orElseThrow().getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(slots.findById(slot.getId()).orElseThrow().getStatus()).isEqualTo(SlotStatus.AVAILABLE);

        Booking second = bookingService.hold(newUser(Role.PLAYER), new BookingDtos.HoldRequest(slot.getId(), 10, 12));
        assertThat(second.getStatus()).isEqualTo(BookingStatus.HELD);
    }

    @Test
    void runningExpiryTwiceIsHarmless() {
        Slot slot = newSlot(LocalTime.of(6, 0));
        Booking b = bookingService.hold(newUser(Role.PLAYER), new BookingDtos.HoldRequest(slot.getId(), 4, 6));
        Instant later = Instant.now().plus(Duration.ofMinutes(20));

        assertThat(bookingService.expireIfOverdue(b.getId(), later)).isTrue();
        assertThat(bookingService.expireIfOverdue(b.getId(), later)).isFalse();   // idempotent
        assertThat(slots.findById(slot.getId()).orElseThrow().getStatus()).isEqualTo(SlotStatus.AVAILABLE);
    }
}
