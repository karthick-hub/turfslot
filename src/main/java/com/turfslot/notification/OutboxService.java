package com.turfslot.notification;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Collection;

/**
 * Transactional outbox.
 *
 * Problem: "save booking, then send to RabbitMQ" can half-fail. Commit OK + broker down = player never
 * told. Broker OK + commit rolled back = player told about a booking that doesn't exist.
 *
 * Fix: write the event as a row in the SAME transaction as the business change (MANDATORY enforces
 * that). Both commit or neither does. OutboxRelay publishes the rows afterwards, retrying until it works.
 * Delivery is at-least-once, so consumers must tolerate duplicates (event id = dedupe key).
 */
@Service
public class OutboxService {

    private final OutboxRepository outbox;
    private final Clock clock;

    public OutboxService(OutboxRepository outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(OutboxEvent.Type type, Long userId, Long bookingId, String message) {
        outbox.save(new OutboxEvent(type, userId, bookingId, message, clock.instant()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordForAll(OutboxEvent.Type type, Collection<Long> userIds, Long bookingId, String message) {
        userIds.forEach(id -> record(type, id, bookingId, message));
    }
}
