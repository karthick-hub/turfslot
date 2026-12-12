package com.turfslot.payment;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/** Always approves. Ref is derived from paymentId, so repeated calls give the same result (idempotent). */
@Component
public class MockPaymentGateway implements PaymentGateway {

    @Override
    public GatewayResult charge(Long paymentId, Long userId, BigDecimal amount) {
        return GatewayResult.ok("mock_pay_" + paymentId);
    }

    @Override
    public GatewayResult status(Long paymentId) {
        return GatewayResult.ok("mock_pay_" + paymentId);
    }

    @Override
    public GatewayResult refund(Long paymentId, String gatewayRef, BigDecimal amount) {
        return GatewayResult.ok("mock_rfnd_" + paymentId);
    }
}
