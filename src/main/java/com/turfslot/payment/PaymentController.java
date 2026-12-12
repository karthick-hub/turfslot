package com.turfslot.payment;

import com.turfslot.auth.AuthUser;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;

@RestController
@RequestMapping("/api/bookings/{bookingId}")
public class PaymentController {

    private final PaymentService service;

    public PaymentController(PaymentService service) {
        this.service = service;
    }

    public record PaymentResponse(Long id, Long bookingId, Payment.Type type, BigDecimal amount, Payment.Status status,
                                  String gatewayRef, String failureReason, Instant createdAt) {
        static PaymentResponse from(Payment p) {
            return new PaymentResponse(p.getId(), p.getBookingId(), p.getType(), p.getAmount(), p.getStatus(),
                    p.getGatewayRef(), p.getFailureReason(), p.getCreatedAt());
        }
    }

    /**
     * Pay my share. Client generates a UUID per "Pay" tap and resends the SAME key on retry,
     * so a double-tap or a retry after a dropped connection never charges twice.
     */
    @PostMapping("/pay")
    public ResponseEntity<PaymentResponse> pay(@AuthenticationPrincipal AuthUser user, @PathVariable Long bookingId,
                                               @RequestHeader("Idempotency-Key") String key) {
        return respond(service.pay(user, bookingId, Payment.Type.SHARE, validKey(key)));
    }

    /** Captain pays whatever is left (allowed once minPlayers have paid). */
    @PostMapping("/cover")
    public ResponseEntity<PaymentResponse> cover(@AuthenticationPrincipal AuthUser user, @PathVariable Long bookingId,
                                                 @RequestHeader("Idempotency-Key") String key) {
        return respond(service.pay(user, bookingId, Payment.Type.COVER, validKey(key)));
    }

    private static String validKey(String key) {
        String k = key.trim();
        if (k.length() < 8 || k.length() > 64) {
            throw new IllegalArgumentException("Idempotency-Key must be 8-64 characters (a UUID is ideal)");
        }
        return k;
    }

    private static ResponseEntity<PaymentResponse> respond(PaymentService.PayResult r) {
        return ResponseEntity.ok()
                .header("Idempotent-Replayed", String.valueOf(r.replayed()))
                .body(PaymentResponse.from(r.payment()));
    }
}
