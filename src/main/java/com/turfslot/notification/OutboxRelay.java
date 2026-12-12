package com.turfslot.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;

/**
 * Polls unpublished outbox rows and hands them to the publisher.
 * A crash after publish but before marking published = the event is sent again next run
 * (at-least-once). Events failing 10 times are left for manual inspection (poison messages).
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    static final int MAX_ATTEMPTS = 10;
    private static final int BATCH = 100;

    private final OutboxRepository outbox;
    private final NotificationPublisher publisher;
    private final Clock clock;

    public OutboxRelay(OutboxRepository outbox, NotificationPublisher publisher, Clock clock) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.outbox.relay-delay-ms}")
    @Transactional
    public int relay() {
        List<OutboxEvent> batch = outbox.findUnpublished(MAX_ATTEMPTS, PageRequest.of(0, BATCH));
        int sent = 0;
        for (OutboxEvent e : batch) {
            try {
                publisher.publish(e);
                e.markPublished(clock.instant());
                sent++;
            } catch (RuntimeException ex) {
                e.recordFailedAttempt();
                log.warn("Publishing outbox event {} failed (attempt {})", e.getId(), e.getAttempts(), ex);
            }
        }
        return sent;
    }
}
