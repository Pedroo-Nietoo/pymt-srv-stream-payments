package com.pedroonietoo.pymt_srv_stream_payments.application.usecases;

import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CreatePaymentInput;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CreatePaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.PaymentRepositoryPort;
import com.pedroonietoo.pymt_srv_stream_payments.domain.exceptions.IdempotencyConflictException;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Money;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.Locale;

@Service
public class CreatePaymentService implements CreatePaymentUseCase {

    private final PaymentRepositoryPort paymentRepositoryPort;
    private final CreatePaymentTransaction createPaymentTransaction;

    public CreatePaymentService(
            PaymentRepositoryPort paymentRepositoryPort,
            CreatePaymentTransaction createPaymentTransaction
    ) {
        this.paymentRepositoryPort = paymentRepositoryPort;
        this.createPaymentTransaction = createPaymentTransaction;
    }

    @Override
    public Payment execute(CreatePaymentInput input) {
        String customerId = input.customerId().trim();
        String idempotencyKey = input.idempotencyKey().trim();
        Money requestedMoney = Money.of(input.amount(), input.currency().trim().toUpperCase(Locale.ROOT));

        var existingPayment = paymentRepositoryPort
                .findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey);
        if (existingPayment.isPresent()) {
            return returnIfSameRequest(existingPayment.get(), customerId, requestedMoney, input);
        }

        CreatePaymentInput normalizedInput = new CreatePaymentInput(
                customerId,
                idempotencyKey,
                requestedMoney.amount(),
                requestedMoney.currency(),
                input.method()
        );

        try {
            return createPaymentTransaction.create(normalizedInput);
        } catch (DataIntegrityViolationException exception) {
            return paymentRepositoryPort.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey)
                    .map(payment -> returnIfSameRequest(payment, customerId, requestedMoney, input))
                    .orElseThrow(() -> exception);
        }
    }

    private Payment returnIfSameRequest(
            Payment payment,
            String customerId,
            Money requestedMoney,
            CreatePaymentInput input
    ) {
        if (!payment.hasSameRequest(customerId, requestedMoney, input.method())) {
            throw new IdempotencyConflictException(
                    "Idempotency-Key was already used with a different payment request"
            );
        }
        return payment;
    }
}
