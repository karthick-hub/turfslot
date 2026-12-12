package com.turfslot.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class LoggingNotificationPublisher implements NotificationPublisher {

    private static final Logger log = LoggerFactory.getLogger(LoggingNotificationPublisher.class);

    @Override
    public void publish(OutboxEvent e) {
        log.info("[NOTIFY] event={} type={} user={} booking={} :: {}",
                e.getId(), e.getType(), e.getRecipientUserId(), e.getBookingId(), e.getMessage());
    }
}
