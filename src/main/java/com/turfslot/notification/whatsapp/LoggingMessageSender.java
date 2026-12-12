package com.turfslot.notification.whatsapp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Default when no WhatsApp provider is configured: prints the message instead of sending it. */
@Component
@ConditionalOnProperty(name = "app.whatsapp.provider", havingValue = "log", matchIfMissing = true)
public class LoggingMessageSender implements MessageSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingMessageSender.class);

    @Override
    public void send(String phone, String text) {
        // Mask the number in logs: personal data
        String masked = phone.length() > 4 ? "******" + phone.substring(phone.length() - 4) : "****";
        log.info("[WHATSAPP] to={} :: {}", masked, text);
    }

    @Override
    public boolean delivers() { return false; }
}
