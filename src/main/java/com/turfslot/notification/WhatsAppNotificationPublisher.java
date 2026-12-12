package com.turfslot.notification;

import com.turfslot.notification.whatsapp.MessageSender;
import com.turfslot.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Delivers outbox events to the player's WhatsApp.
 * If the provider fails, MessageSender throws and the OutboxRelay retries the event later.
 */
@Component
public class WhatsAppNotificationPublisher implements NotificationPublisher {

    private static final Logger log = LoggerFactory.getLogger(WhatsAppNotificationPublisher.class);

    private final UserRepository users;
    private final MessageSender sender;

    public WhatsAppNotificationPublisher(UserRepository users, MessageSender sender) {
        this.users = users;
        this.sender = sender;
    }

    @Override
    public void publish(OutboxEvent e) {
        log.info("[NOTIFY] event={} type={} user={} booking={} :: {}",
                e.getId(), e.getType(), e.getRecipientUserId(), e.getBookingId(), e.getMessage());
        users.findById(e.getRecipientUserId()).ifPresent(u ->
                sender.send(u.getPhone(), "⚽ TurfSlot: " + e.getMessage()));
    }
}
