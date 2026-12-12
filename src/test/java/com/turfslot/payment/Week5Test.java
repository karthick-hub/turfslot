package com.turfslot.payment;

import com.turfslot.audit.AuditLog;
import com.turfslot.audit.AuditService;
import com.turfslot.auth.AuthUser;
import com.turfslot.booking.Booking;
import com.turfslot.booking.BookingRepository;
import com.turfslot.booking.BookingStatus;
import com.turfslot.ratelimit.InMemoryRateLimiter;
import com.turfslot.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class Week5Test extends PaymentTestSupport {

    @MockitoBean PaymentGateway gateway;
    @Autowired ReconciliationJob reconciliation;
    @Autowired AuditService audit;
    @Autowired BookingRepository bookings;
    @Autowired MockMvc mvc;

    // ---------- reconciliation ----------

    @Test
    void timedOutPayment_reconciledAsCharged_confirmsBooking() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 2);
        AuthUser friend = joined(b);
        doReturn(PaymentGateway.GatewayResult.ok("p1")).when(gateway).charge(any(), any(), any());
        pay(captain, b);

        doThrow(new RuntimeException("Read timed out")).when(gateway).charge(any(), any(), any());
        Payment stuck = pay(friend, b).payment();
        assertThat(stuck.getStatus()).isEqualTo(Payment.Status.PENDING);

        // Gateway says: yes, that charge went through.
        doReturn(PaymentGateway.GatewayResult.ok("p2_late")).when(gateway).status(any());
        // (other tests share this DB, so check this payment, not the job's total count)
        reconciliation.reconcile(Instant.now().plus(Duration.ofMinutes(4)));   // not stale yet
        assertThat(payments.findById(stuck.getId()).orElseThrow().getStatus()).isEqualTo(Payment.Status.PENDING);
        assertThat(reconciliation.reconcile(Instant.now().plus(Duration.ofMinutes(6)))).isGreaterThanOrEqualTo(1);

        assertThat(payments.findById(stuck.getId()).orElseThrow().getStatus()).isEqualTo(Payment.Status.SUCCESS);
        assertThat(bookings.findById(b.getId()).orElseThrow().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void timedOutPayment_gatewayNeverSawIt_markedFailed_playerCanRetry() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);
        doThrow(new RuntimeException("connect timed out")).when(gateway).charge(any(), any(), any());
        Payment stuck = pay(captain, b).payment();

        doReturn(null).when(gateway).status(any());
        reconciliation.reconcile(Instant.now().plus(Duration.ofMinutes(6)));
        assertThat(payments.findById(stuck.getId()).orElseThrow().getStatus()).isEqualTo(Payment.Status.FAILED);

        doReturn(PaymentGateway.GatewayResult.ok("retry_ok")).when(gateway).charge(any(), any(), any());
        assertThat(pay(captain, b).payment().getStatus()).isEqualTo(Payment.Status.SUCCESS);
    }

    @Test
    void gatewayStatusCheckFails_paymentLeftPendingForNextRun() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);
        doThrow(new RuntimeException("timeout")).when(gateway).charge(any(), any(), any());
        Payment stuck = pay(captain, b).payment();
        doThrow(new RuntimeException("gateway down")).when(gateway).status(any());
        reconciliation.reconcile(Instant.now().plus(Duration.ofMinutes(6)));
        assertThat(payments.findById(stuck.getId()).orElseThrow().getStatus()).isEqualTo(Payment.Status.PENDING);
    }

    // ---------- audit ----------

    @Test
    void auditTrailRecordsBookingLifecycle() {
        doReturn(PaymentGateway.GatewayResult.ok("ok")).when(gateway).charge(any(), any(), any());
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "600", 2, 2);
        AuthUser friend = joined(b);
        pay(captain, b);
        pay(friend, b);
        bookingService.cancel(captain, b.getId());

        assertThat(audit.history(AuditService.Entity.BOOKING, b.getId()))
                .extracting(AuditLog::getAction)
                .containsExactly("BOOKING_HELD", "BOOKING_CONFIRMED", "BOOKING_CANCELLED");
        AuditLog held = audit.history(AuditService.Entity.BOOKING, b.getId()).get(0);
        assertThat(held.getActorId()).isEqualTo(captain.id());
    }

    // ---------- rate limiting ----------

    @Test
    void loginBruteForce_isThrottledPerIp() throws Exception {
        String body = "{\"phone\":\"9999999999\",\"password\":\"wrongpass1\"}";
        for (int i = 0; i < 10; i++) {
            mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body)
                            .with(r -> { r.setRemoteAddr("10.66.0.1"); return r; }))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(r -> { r.setRemoteAddr("10.66.0.1"); return r; }))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        // a different IP is unaffected
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(r -> { r.setRemoteAddr("10.66.0.2"); return r; }))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenBucketUnit() {
        InMemoryRateLimiter rl = new InMemoryRateLimiter();
        for (int i = 0; i < 3; i++) assertThat(rl.tryAcquire("k", 3, Duration.ofHours(1))).isZero();
        long wait = rl.tryAcquire("k", 3, Duration.ofHours(1));
        assertThat(wait).isBetween(1L, 1200L);   // one token refills every 20 minutes
        assertThat(rl.tryAcquire("other", 3, Duration.ofHours(1))).isZero();
    }
}
