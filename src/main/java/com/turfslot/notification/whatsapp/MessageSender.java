package com.turfslot.notification.whatsapp;

/**
 * Sends a text message to a phone number (WhatsApp today; SMS would be another implementation).
 * Must throw if the provider did not accept the message, so callers can retry.
 */
public interface MessageSender {
    void send(String phone, String text);

    /** True when messages really leave the server (false = log-only demo mode). */
    boolean delivers();

    /** Shown to the user: where to look for the code. */
    default String channel() { return "WhatsApp"; }
}
