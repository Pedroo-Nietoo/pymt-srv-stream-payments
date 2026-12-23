package com.pedroonietoo.pymt_srv_stream_payments.application.usecases;

import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CreatePaymentInput;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.OutboxEventPort;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.PaymentRepositoryPort;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentCreatedEvent;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentMethod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CreatePaymentTransactionTest {

    @Mock
    private PaymentRepositoryPort paymentRepositoryPort;

    @Mock
    private OutboxEventPort outboxEventPort;

    @InjectMocks
    private CreatePaymentTransaction transaction;

    @Test
    void shouldPersistPaymentAndVersionedOutboxEventInSameUseCaseTransaction() {
        var input = new CreatePaymentInput(
                "cust-1", "key", new BigDecimal("12.34"), "BRL", PaymentMethod.PIX
        );
        when(paymentRepositoryPort.save(any(Payment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Payment payment = transaction.create(input);

        ArgumentCaptor<EventEnvelope<?>> envelope = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outboxEventPort).saveEvent(envelope.capture());
        assertEquals(1, envelope.getValue().schemaVersion());
        assertEquals(PaymentCreatedEvent.EVENT_TYPE, envelope.getValue().eventType());
        assertEquals(payment.getId().toString(), envelope.getValue().aggregateId());
        assertEquals(envelope.getValue().eventId(),
                ((PaymentCreatedEvent) envelope.getValue().payload()).eventId());
    }
}
