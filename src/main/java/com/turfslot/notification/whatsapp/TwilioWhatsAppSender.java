package com.turfslot.notification.whatsapp;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * Real WhatsApp (or SMS, app.whatsapp.twilio.channel=sms) delivery through Twilio's REST API (no SDK: one form POST).
 * Enable with app.whatsapp.provider=twilio and TWILIO_ACCOUNT_SID / TWILIO_AUTH_TOKEN / TWILIO_WHATSAPP_FROM.
 * With Twilio's free sandbox, each recipient first sends "join <code>" to the sandbox number once.
 */
@Component
@ConditionalOnProperty(name = "app.whatsapp.provider", havingValue = "twilio")   // channel: whatsapp | sms
public class TwilioWhatsAppSender implements MessageSender {

    private final RestClient http;
    private final String accountSid;
    private final String from;
    private final String countryCode;
    private final String prefix;   // "whatsapp:" or "" for plain SMS

    public TwilioWhatsAppSender(RestClient.Builder builder,
                                @Value("${app.whatsapp.twilio.account-sid}") String accountSid,
                                @Value("${app.whatsapp.twilio.auth-token}") String authToken,
                                @Value("${app.whatsapp.twilio.from}") String from,
                                @Value("${app.whatsapp.country-code:+91}") String countryCode,
                                @Value("${app.whatsapp.twilio.channel:whatsapp}") String channel) {
        this.prefix = "sms".equalsIgnoreCase(channel) ? "" : "whatsapp:";
        this.accountSid = accountSid;
        this.from = prefix + from.replaceFirst("^whatsapp:", "");
        this.countryCode = countryCode;
        this.http = builder.baseUrl("https://api.twilio.com/2010-04-01")
                .defaultHeaders(h -> h.setBasicAuth(accountSid, authToken))
                .build();
    }

    @Override
    public void send(String phone, String text) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("From", from);
        form.add("To", prefix + (phone.startsWith("+") ? phone : countryCode + phone));
        form.add("Body", text);
        // Non-2xx -> RestClient throws -> caller (outbox relay) retries later
        http.post().uri("/Accounts/{sid}/Messages.json", accountSid)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public boolean delivers() { return true; }

    @Override
    public String channel() { return prefix.isEmpty() ? "SMS" : "WhatsApp"; }
}
