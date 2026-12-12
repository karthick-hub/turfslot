package com.turfslot.booking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

/** Every 30s: replacement offers past their deadline pass to the next waitlisted player. */
@Component
public class SwapOfferExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(SwapOfferExpiryJob.class);

    private final BookingParticipantRepository participants;
    private final TeamService teamService;
    private final Clock clock;

    public SwapOfferExpiryJob(BookingParticipantRepository participants, TeamService teamService, Clock clock) {
        this.participants = participants;
        this.teamService = teamService;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.booking.expiry-job-delay-ms}")
    public void run() {
        expireAt(clock.instant());
    }

    public int expireAt(Instant now) {
        int n = 0;
        for (Long id : participants.findExpiredOfferIds(now)) {
            try {
                if (teamService.expireOffer(id, now)) n++;
            } catch (RuntimeException e) {
                log.error("Expiring swap offer {} failed", id, e);
            }
        }
        return n;
    }
}
