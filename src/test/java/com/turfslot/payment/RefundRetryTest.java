package com.turfslot.payment;

import com.turfslot.auth.AuthUser;
import com.turfslot.booking.Booking;
import com.turfslot.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest
class RefundRetryTest extends PaymentTestSupport {

    @MockitoBean PaymentGateway gateway;
    @Autowired RefundJob refundJob;

    private Payment cancelledPayment() {
        doReturn(PaymentGateway.GatewayResult.ok("pay_ref")).when(gateway).charge(any(), any(), any());
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);
        Payment p = pay(captain, b).payment();
        bookingService.cancel(captain, b.getId());
        return p;
    }

    @Test
    void failingRefund_backsOffExponentially_thenGivesUpAfter5() {
        Payment p = cancelledPayment();
        doThrow(new RuntimeException("gateway down")).when(gateway).refund(any(), any(), any());

        Instant t = Instant.now().plusSeconds(1);
        refundJob.processDue(t);
        Payment after1 = payments.findById(p.getId()).orElseThrow();
        assertThat(after1.getRefundAttempts()).isEqualTo(1);
        // DB stores microseconds, Java has nanoseconds -> compare with a tiny tolerance
        assertThat(after1.getNextRefundAt()).isCloseTo(t.plus(Duration.ofMinutes(1)),
                org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.MILLIS));

        refundJob.processDue(t.plusSeconds(30));   // too early: backoff not over, no new attempt
        assertThat(payments.findById(p.getId()).orElseThrow().getRefundAttempts()).isEqualTo(1);

        // attempts 2..5 (jumping far ahead each time)
        for (int i = 2; i <= 5; i++) {
            refundJob.processDue(t.plus(Duration.ofHours(i)));
        }
        Payment gaveUp = payments.findById(p.getId()).orElseThrow();
        assertThat(gaveUp.getStatus()).isEqualTo(Payment.Status.REFUND_FAILED);
        assertThat(gaveUp.getRefundAttempts()).isEqualTo(5);
    }

    @Test
    void refundSucceedsOnRetry() {
        Payment p = cancelledPayment();
        when(gateway.refund(any(), any(), any()))
                .thenReturn(PaymentGateway.GatewayResult.declined("timeout"))
                .thenReturn(PaymentGateway.GatewayResult.ok("rf_123"));

        Instant t = Instant.now().plusSeconds(1);
        refundJob.processDue(t);
        refundJob.processDue(t.plus(Duration.ofMinutes(2)));

        Payment done = payments.findById(p.getId()).orElseThrow();
        assertThat(done.getStatus()).isEqualTo(Payment.Status.REFUNDED);
        assertThat(done.getRefundRef()).isEqualTo("rf_123");
    }
}
