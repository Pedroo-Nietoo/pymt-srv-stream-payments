package com.pedroonietoo.pymt_srv_stream_payments.domain.events;

import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Money;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentMethod;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record PaymentCreatedEvent(
        UUID eventId,
        UUID paymentId,
        String customerId,
        String idempotencyKey,
        BigDecimal amount,
        String currency,
        PaymentMethod method,
        PaymentStatus status,
        Instant occurredAt
) {
    public static final String EVENT_TYPE = "PAYMENT_INITIATED";

    public static PaymentCreatedEvent from(Payment payment) {
        return from(payment, UUID.randomUUID());
    }

    public static PaymentCreatedEvent from(Payment payment, UUID eventId) {
        Objects.requireNonNull(payment, "Payment cannot be null");
        Money money = Objects.requireNonNull(payment.getMoney(), "Money cannot be null");
        return new PaymentCreatedEvent(
                eventId,
                payment.getId(),
                payment.getCustomerId(),
                payment.getIdempotencyKey(),
                money.amount(),
                money.currency(),
                payment.getMethod(),
                payment.getStatus(),
                Instant.now()
        );
    }
}