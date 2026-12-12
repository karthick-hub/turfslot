package com.turfslot.payment;

import com.turfslot.auth.AuthUser;
import com.turfslot.booking.Booking;
import com.turfslot.booking.BookingParticipant;
import com.turfslot.booking.BookingParticipantRepository;
import com.turfslot.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** Replaces the always-OK mock gateway with a Mockito mock we can script. */
@SpringBootTest
class GatewayFailureTest extends PaymentTestSupport {

    @MockitoBean PaymentGateway gateway;
    @Autowired BookingParticipantRepository participants;

    @Test
    void declinedCard_paymentFailed_playerCanRetryWithNewKey() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);

        when(gateway.charge(any(), any(), any())).thenReturn(PaymentGateway.GatewayResult.declined("Insufficient funds"));
        Payment failed = pay(captain, b).payment();
        assertThat(failed.getStatus()).isEqualTo(Payment.Status.FAILED);
        assertThat(failed.getFailureReason()).isEqualTo("Insufficient funds");
        assertThat(participants.findByBookingIdAndUserId(b.getId(), captain.id()).orElseThrow().getStatus())
                .isEqualTo(BookingParticipant.Status.JOINED);

        when(gateway.charge(any(), any(), any())).thenReturn(PaymentGateway.GatewayResult.ok("ok_ref"));
        assertThat(pay(captain, b).payment().getStatus()).isEqualTo(Payment.Status.SUCCESS);
    }

    @Test
    void gatewayTimeout_staysPending_andBlocksASecondPayment() {
        AuthUser captain = user(Role.PLAYER);
        Booking b = heldBooking(captain, "800", 2, 4);

        when(gateway.charge(any(), any(), any())).thenThrow(new RuntimeException("Read timed out"));
        Payment unknown = pay(captain, b).payment();
        assertThat(unknown.getStatus()).isEqualTo(Payment.Status.PENDING);

        // A new tap with a new key must NOT charge again while the first outcome is unknown.
        // doReturn, not when(...): when() would call the mock, which is still stubbed to throw
        org.mockito.Mockito.doReturn(PaymentGateway.GatewayResult.ok("x")).when(gateway).charge(any(), any(), any());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> pay(captain, b))
                .hasMessageContaining("in progress");
    }
}
