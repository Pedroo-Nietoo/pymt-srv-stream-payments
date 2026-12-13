package com.pedroonietoo.pymt_srv_stream_payments.domain.events;

import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;

import java.util.UUID;

public record PaymentCancellationRequestedEvent(
        UUID paymentId,
        String customerId,
        String idempotencyKey
) {
    public static final String EVENT_TYPE = "PAYMENT_CANCELLATION_REQUESTED";

    public static PaymentCancellationRequestedEvent from(Payment payment) {
        return new PaymentCancellationRequestedEvent(
                payment.getId(),
                payment.getCustomerId(),
                payment.getIdempotencyKey()
        );
    }
}
