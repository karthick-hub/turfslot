package com.turfslot.notification;

/**
 * Where outbox events go. LoggingNotificationPublisher today (no broker needed to run the project).
 * A RabbitNotificationPublisher using RabbitTemplate.convertAndSend("turfslot.notifications", ...)
 * plugs in here once RabbitMQ runs in Docker Compose; nothing else changes.
 * Must throw if delivery failed, so the relay retries.
 */
public interface NotificationPublisher {
    void publish(OutboxEvent event);
}
