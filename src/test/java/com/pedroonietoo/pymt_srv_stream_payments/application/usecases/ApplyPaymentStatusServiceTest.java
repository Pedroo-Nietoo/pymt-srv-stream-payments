package com.pedroonietoo.pymt_srv_stream_payments.application.usecases;

import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.PaymentRepositoryPort;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.ProcessedEventPort;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentStatusChangedEvent;
import com.pedroonietoo.pymt_srv_stream_payments.domain.exceptions.PaymentNotFoundException;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Money;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentMethod;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class ApplyPaymentStatusServiceTest {

    @Mock
    private PaymentRepositoryPort paymentRepositoryPort;

    @Mock
    private ProcessedEventPort processedEventPort;

    @InjectMocks
    private ApplyPaymentStatusService service;

    @Test
    void shouldApplyResultAndPersistInboxEntry() {
        Payment payment = Payment.create(
                "cust-1", "key", Money.of(new BigDecimal("10"), "BRL"), PaymentMethod.PIX
        );
        var event = statusEvent(payment.getId(), PaymentStatus.APPROVED);
        when(processedEventPort.registerIfNew(
                eq(event.eventId()), eq(event.eventType()), eq(event.aggregateId()), any(Instant.class)
        )).thenReturn(true);
        when(paymentRepositoryPort.findById(payment.getId())).thenReturn(Optional.of(payment));

        service.execute(event);

        assertEquals(PaymentStatus.APPROVED, payment.getStatus());
        verify(paymentRepositoryPort).save(payment);
    }

    @Test
    void shouldIgnoreDuplicateEventWithoutLoadingPayment() {
        UUID paymentId = UUID.randomUUID();
        var event = statusEvent(paymentId, PaymentStatus.APPROVED);
        when(processedEventPort.registerIfNew(
                eq(event.eventId()), eq(event.eventType()), eq(event.aggregateId()), any(Instant.class)
        )).thenReturn(false);

        service.execute(event);

        verify(paymentRepositoryPort, never()).findById(paymentId);
        verify(paymentRepositoryPort, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldFailAndAllowBrokerRetryWhenPaymentIsMissing() {
        UUID paymentId = UUID.randomUUID();
        var event = statusEvent(paymentId, PaymentStatus.APPROVED);
        when(processedEventPort.registerIfNew(
                eq(event.eventId()), eq(event.eventType()), eq(event.aggregateId()), any(Instant.class)
        )).thenReturn(true);
        when(paymentRepositoryPort.findById(paymentId)).thenReturn(Optional.empty());

        assertThrows(PaymentNotFoundException.class, () -> service.execute(event));
    }

    @Test
    void shouldRejectUnsupportedEnvelopeBeforeRegisteringInbox() {
        UUID paymentId = UUID.randomUUID();
        List<EventEnvelope<PaymentStatusChangedEvent>> unsupportedEvents = List.of(
                new EventEnvelope<>(
                        UUID.randomUUID(), "PAYMENT_STATUS_CHANGED", 2, "PAYMENT",
                        paymentId.toString(), Instant.now(),
                        new PaymentStatusChangedEvent(paymentId, PaymentStatus.APPROVED, null)
                ),
                new EventEnvelope<>(
                        UUID.randomUUID(), "UNSUPPORTED_EVENT", 1, "PAYMENT",
                        paymentId.toString(), Instant.now(),
                        new PaymentStatusChangedEvent(paymentId, PaymentStatus.APPROVED, null)
                ),
                new EventEnvelope<>(
                        UUID.randomUUID(), "PAYMENT_STATUS_CHANGED", 1, "ORDER",
                        paymentId.toString(), Instant.now(),
                        new PaymentStatusChangedEvent(paymentId, PaymentStatus.APPROVED, null)
                )
        );
        for (EventEnvelope<PaymentStatusChangedEvent> event : unsupportedEvents) {
            assertThrows(IllegalArgumentException.class, () -> service.execute(event));
        }
        verifyNoInteractions(processedEventPort);
    }

    @Test
    void shouldRejectAnAggregateIdThatDoesNotMatchThePayload() {
        UUID payloadId = UUID.randomUUID();
        var event = new EventEnvelope<>(
                UUID.randomUUID(), "PAYMENT_STATUS_CHANGED", 1, "PAYMENT",
                UUID.randomUUID().toString(), Instant.now(),
                new PaymentStatusChangedEvent(payloadId, PaymentStatus.APPROVED, null)
        );

        assertThrows(IllegalArgumentException.class, () -> service.execute(event));
        verifyNoInteractions(processedEventPort);
    }

    @Test
    void shouldRejectNonResultStatuses() {
        for (PaymentStatus status : new PaymentStatus[]{PaymentStatus.PENDING, PaymentStatus.CANCELLATION_REQUESTED}) {
            UUID paymentId = UUID.randomUUID();
            var event = statusEvent(paymentId, status);
            when(processedEventPort.registerIfNew(
                    eq(event.eventId()), eq(event.eventType()), eq(event.aggregateId()), any(Instant.class)
            )).thenReturn(true);
            when(paymentRepositoryPort.findById(paymentId)).thenReturn(Optional.of(Payment.create(
                    "cust-1", "key", Money.of(new BigDecimal("10"), "BRL"), PaymentMethod.PIX
            )));

            assertThrows(IllegalArgumentException.class, () -> service.execute(event));
        }

        verify(paymentRepositoryPort, never()).save(any());
    }

    @Test
    void shouldRejectAnInvalidDomainTransition() {
        Payment payment = Payment.create(
                "cust-1", "key", Money.of(new BigDecimal("10"), "BRL"), PaymentMethod.PIX
        );
        payment.approve();
        var event = statusEvent(payment.getId(), PaymentStatus.FAILED);
        when(processedEventPort.registerIfNew(
                eq(event.eventId()), eq(event.eventType()), eq(event.aggregateId()), any(Instant.class)
        )).thenReturn(true);
        when(paymentRepositoryPort.findById(payment.getId())).thenReturn(Optional.of(payment));

        assertThrows(IllegalStateException.class, () -> service.execute(event));
        verify(paymentRepositoryPort, never()).save(any());
    }

    private EventEnvelope<PaymentStatusChangedEvent> statusEvent(UUID paymentId, PaymentStatus status) {
        return new EventEnvelope<>(
                UUID.randomUUID(),
                "PAYMENT_STATUS_CHANGED",
                1,
                "PAYMENT",
                paymentId.toString(),
                Instant.now(),
                new PaymentStatusChangedEvent(paymentId, status, null)
        );
    }
}
