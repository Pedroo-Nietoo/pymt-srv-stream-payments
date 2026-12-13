package com.pedroonietoo.pymt_srv_stream_payments.domain.events;

import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentStatus;

import java.util.UUID;

public record PaymentStatusChangedEvent(
        UUID paymentId,
        PaymentStatus status,
        String failureReason
) {
}
