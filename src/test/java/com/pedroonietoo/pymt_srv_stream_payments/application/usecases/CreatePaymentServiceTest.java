package com.pedroonietoo.pymt_srv_stream_payments.application.usecases;

import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CreatePaymentInput;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.PaymentRepositoryPort;
import com.pedroonietoo.pymt_srv_stream_payments.domain.exceptions.IdempotencyConflictException;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Money;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentMethod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CreatePaymentServiceTest {

    @Mock
    private PaymentRepositoryPort paymentRepositoryPort;

    @Mock
    private CreatePaymentTransaction createPaymentTransaction;

    @InjectMocks
    private CreatePaymentService createPaymentService;

    @Test
    void shouldReturnExistingPaymentForTheSameCustomerAndRequest() {
        var input = new CreatePaymentInput(
                "cust-1", "existing-key", new BigDecimal("100.00"), "BRL", PaymentMethod.PIX
        );
        Payment existingPayment = Payment.create(
                "cust-1", "existing-key", Money.of(new BigDecimal("100"), "BRL"), PaymentMethod.PIX
        );
        when(paymentRepositoryPort.findByCustomerIdAndIdempotencyKey("cust-1", "existing-key"))
                .thenReturn(Optional.of(existingPayment));

        Payment result = createPaymentService.execute(input);

        assertEquals(existingPayment, result);
        verify(createPaymentTransaction, never()).create(any());
    }

    @Test
    void shouldRejectReusingKeyWithDifferentRequest() {
        var input = new CreatePaymentInput(
                "cust-1", "existing-key", new BigDecimal("101.00"), "BRL", PaymentMethod.PIX
        );
        Payment existingPayment = Payment.create(
                "cust-1", "existing-key", Money.of(new BigDecimal("100"), "BRL"), PaymentMethod.PIX
        );
        when(paymentRepositoryPort.findByCustomerIdAndIdempotencyKey("cust-1", "existing-key"))
                .thenReturn(Optional.of(existingPayment));

        assertThrows(IdempotencyConflictException.class, () -> createPaymentService.execute(input));
    }

    @Test
    void shouldCreatePaymentWhenKeyIsNew() {
        var input = new CreatePaymentInput(
                "cust-1", "new-key", new BigDecimal("100"), "brl", PaymentMethod.PIX
        );
        Payment createdPayment = Payment.create(
                "cust-1", "new-key", Money.of(new BigDecimal("100"), "BRL"), PaymentMethod.PIX
        );
        when(paymentRepositoryPort.findByCustomerIdAndIdempotencyKey("cust-1", "new-key"))
                .thenReturn(Optional.empty());
        when(createPaymentTransaction.create(any(CreatePaymentInput.class))).thenReturn(createdPayment);

        Payment result = createPaymentService.execute(input);

        assertEquals(createdPayment, result);
        verify(createPaymentTransaction).create(new CreatePaymentInput(
                "cust-1", "new-key", new BigDecimal("100.00"), "BRL", PaymentMethod.PIX
        ));
    }
}
