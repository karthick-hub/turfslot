package com.turfslot.auth.otp;

import com.turfslot.notification.whatsapp.MessageSender;
import com.turfslot.user.Role;
import com.turfslot.user.User;
import com.turfslot.user.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Phone login with one-time codes.
 *  - 6 random digits (SecureRandom), valid 5 minutes, only the newest code works
 *  - stored as HMAC-SHA256 (a DB leak doesn't reveal live codes), compared in constant time
 *  - 5 wrong tries burn the code; 30 s between sends; max 5 sends per phone per hour
 */
@Service
public class OtpService {

    public record SendResult(long expiresInSeconds, long resendAfterSeconds, String demoCode, String channel) { }

    /** Thrown when the code is right but the phone has no account yet: the client must send a name. */
    public static class NameRequiredException extends RuntimeException {
        public NameRequiredException() { super("NAME_REQUIRED"); }
    }

    /** The WhatsApp provider refused or was unreachable. */
    public static class DeliveryFailedException extends RuntimeException {
        public DeliveryFailedException() {
            super("We couldn't send the code right now. Please try again in a minute.");
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OtpService.class);

    /** Too many sends: the client should wait. */
    public static class TooSoonException extends RuntimeException {
        private final long retryAfterSeconds;
        public TooSoonException(String msg, long retryAfterSeconds) { super(msg); this.retryAfterSeconds = retryAfterSeconds; }
        public long retryAfterSeconds() { return retryAfterSeconds; }
    }

    private final OtpRepository otps;
    private final UserRepository users;
    private final MessageSender sender;
    private final Clock clock;
    private final SecretKeySpec hmacKey;
    private final SecureRandom random = new SecureRandom();
    private final Duration ttl;
    private final Duration resendGap;
    private final int maxAttempts;
    private final int perHour;
    private final boolean showCodeInDemo;
    private final String demoPhonePrefix;

    public OtpService(OtpRepository otps, UserRepository users, MessageSender sender, Clock clock,
                      @Value("${app.jwt.secret}") String serverSecret,
                      @Value("${app.otp.ttl-minutes:5}") long ttlMinutes,
                      @Value("${app.otp.resend-seconds:30}") long resendSeconds,
                      @Value("${app.otp.max-attempts:5}") int maxAttempts,
                      @Value("${app.otp.per-hour:5}") int perHour,
                      @Value("${app.otp.demo-show-code:false}") boolean showCodeInDemo,
                      @Value("${app.otp.demo-phone-prefix:}") String demoPhonePrefix) {
        this.otps = otps;
        this.users = users;
        this.sender = sender;
        this.clock = clock;
        this.hmacKey = new SecretKeySpec(serverSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.ttl = Duration.ofMinutes(ttlMinutes);
        this.resendGap = Duration.ofSeconds(resendSeconds);
        this.maxAttempts = maxAttempts;
        this.perHour = perHour;
        this.showCodeInDemo = showCodeInDemo;
        this.demoPhonePrefix = demoPhonePrefix;
    }

    @Transactional
    public SendResult send(String phone) {
        Instant now = clock.instant();
        otps.findFirstByPhoneOrderByCreatedAtDesc(phone).ifPresent(last -> {
            Duration since = Duration.between(last.getCreatedAt(), now);
            if (since.compareTo(resendGap) < 0) {
                long wait = resendGap.minus(since).toSeconds() + 1;
                throw new TooSoonException("Please wait " + wait + "s before asking for a new code", wait);
            }
        });
        if (otps.countByPhoneAndCreatedAtAfter(phone, now.minus(Duration.ofHours(1))) >= perHour) {
            throw new TooSoonException("Too many codes requested for this number. Try again in an hour.", 3600);
        }

        String code = String.format("%06d", random.nextInt(1_000_000));
        otps.retireOpenCodes(phone, now);
        otps.save(new OtpCode(phone, hash(phone, code), now, now.plus(ttl)));
        // Seeded demo players have fake numbers nobody can receive on: show their code on screen instead.
        if (!demoPhonePrefix.isEmpty() && phone.startsWith(demoPhonePrefix)) {
            return new SendResult(ttl.toSeconds(), resendGap.toSeconds(), code, sender.channel());
        }
        // Sent inside the transaction on purpose: if the provider rejects it, no unusable code is stored.
        try {
            sender.send(phone, "Your TurfSlot login code is " + code + ". It expires in " + ttl.toMinutes()
                    + " minutes. Don't share it with anyone.");
        } catch (RuntimeException e) {
            log.warn("OTP delivery failed: {}", e.toString());
            throw new DeliveryFailedException();   // rolls back: no unusable code stays stored
        }

        // Demo mode only (no WhatsApp provider configured): hand the code back so people can try the app.
        String demo = (showCodeInDemo && !sender.delivers()) ? code : null;
        return new SendResult(ttl.toSeconds(), resendGap.toSeconds(), demo, sender.channel());
    }

    /** Checks the code and returns the user, creating a PLAYER account on first login. */
    @Transactional(noRollbackFor = BadCredentialsException.class)   // keep the attempts++ when the code is wrong
    public User verify(String phone, String code, String name) {
        Instant now = clock.instant();
        OtpCode otp = otps.findLatestOpenForUpdate(phone)
                .filter(o -> o.usable(now, maxAttempts))
                .orElseThrow(() -> new BadCredentialsException("Code expired or not requested. Ask for a new one."));

        boolean match = MessageDigest.isEqual(
                otp.getCodeHash().getBytes(StandardCharsets.UTF_8),
                hash(phone, code).getBytes(StandardCharsets.UTF_8));
        if (!match) {
            otp.wrongAttempt();
            int left = maxAttempts - otp.getAttempts();
            throw new BadCredentialsException(left > 0
                    ? "Wrong code. " + left + " attempt" + (left == 1 ? "" : "s") + " left."
                    : "Wrong code. This code is now blocked; ask for a new one.");
        }

        User user = users.findByPhone(phone).orElse(null);
        if (user == null) {
            if (name == null || name.isBlank()) throw new NameRequiredException();   // code stays valid
            user = users.save(new User(name.strip(), phone, null, Role.PLAYER));
        }
        otp.consume(now);
        return user;
    }

    private String hash(String phone, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(hmacKey);
            return HexFormat.of().formatHex(mac.doFinal((phone + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC unavailable", e);
        }
    }
}
