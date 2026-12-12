package com.turfslot.booking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Every 30s: release slots whose 15-minute hold ran out.
 *
 * Interview notes:
 * - fixedDelay (not fixedRate): next run starts 30s after the previous one FINISHES, so runs never overlap.
 * - Batches of 100, each booking in its own transaction: one bad row can't block the rest.
 * - Race with Week-3 "confirm": both touch the same booking; @Version makes the loser fail,
 *   and we just skip it here.
 * - Multiple app instances would all run this job. Fine for correctness (the conditional updates
 *   make it idempotent) but wasteful; ShedLock or a Redis lock fixes that later.
 * - Worst case a slot is released ~30s late. Acceptable for turf booking.
 */
@Component
public class HoldExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(HoldExpiryJob.class);
    private static final int BATCH = 100;

    private final BookingRepository bookings;
    private final BookingService service;
    private final Clock clock;

    public HoldExpiryJob(BookingRepository bookings, BookingService service, Clock clock) {
        this.bookings = bookings;
        this.service = service;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.booking.expiry-job-delay-ms}")
    public void run() {
        expireAt(clock.instant());
    }

    /** Separate from run() so tests can pass "now + 20 minutes" without waiting. */
    public int expireAt(Instant now) {
        List<Long> ids = bookings.findExpiredHoldIds(now, PageRequest.of(0, BATCH));
        int expired = 0;
        for (Long id : ids) {
            try {
                if (service.expireIfOverdue(id, now)) {
                    expired++;
                }
            } catch (ObjectOptimisticLockingFailureException e) {
                log.info("Booking {} changed while expiring (probably confirmed); skipping", id);
            } catch (RuntimeException e) {
                log.error("Failed to expire booking {}", id, e);
            }
        }
        if (expired > 0) {
            log.info("Expired {} held booking(s)", expired);
        }
        return expired;
    }
}
