package com.pedroonietoo.pymt_srv_stream_payments.application.usecases;

import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.OutboxEventPort;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.PaymentRepositoryPort;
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
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CancelPaymentServiceTest {

    @Mock
    private PaymentRepositoryPort paymentRepositoryPort;

    @Mock
    private OutboxEventPort outboxEventPort;

    @InjectMocks
    private CancelPaymentService cancelPaymentService;

    @Test
    void shouldRecordCancellationRequestAndPublishCommandAtomically() {
        UUID paymentId = UUID.randomUUID();
        Payment payment = Payment.create(
                "cust-1", "key", Money.of(new BigDecimal("10"), "BRL"), PaymentMethod.PIX
        );
        when(paymentRepositoryPort.findByIdAndCustomerId(paymentId, "cust-1")).thenReturn(Optional.of(payment));
        when(paymentRepositoryPort.save(payment)).thenReturn(payment);

        Payment result = cancelPaymentService.execute(paymentId, "cust-1");

        assertEquals(PaymentStatus.CANCELLATION_REQUESTED, result.getStatus());
        verify(paymentRepositoryPort).save(payment);
        verify(outboxEventPort).saveEvent(any(EventEnvelope.class));
    }

    @Test
    void shouldNotPublishDuplicateCancellationCommand() {
        UUID paymentId = UUID.randomUUID();
        Payment payment = Payment.create(
                "cust-1", "key", Money.of(new BigDecimal("10"), "BRL"), PaymentMethod.PIX
        );
        payment.requestCancellation();
        when(paymentRepositoryPort.findByIdAndCustomerId(paymentId, "cust-1")).thenReturn(Optional.of(payment));

        cancelPaymentService.execute(paymentId, "cust-1");

        verify(paymentRepositoryPort, never()).save(any());
        verify(outboxEventPort, never()).saveEvent(any());
    }

    @Test
    void shouldThrowWhenPaymentDoesNotBelongToCustomerOrDoesNotExist() {
        UUID paymentId = UUID.randomUUID();
        when(paymentRepositoryPort.findByIdAndCustomerId(paymentId, "cust-1")).thenReturn(Optional.empty());

        assertThrows(PaymentNotFoundException.class, () -> cancelPaymentService.execute(paymentId, "cust-1"));
    }
}
