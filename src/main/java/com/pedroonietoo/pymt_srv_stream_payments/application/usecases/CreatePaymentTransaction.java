package com.pedroonietoo.pymt_srv_stream_payments.application.usecases;

import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CreatePaymentInput;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.OutboxEventPort;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.PaymentRepositoryPort;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentCreatedEvent;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Money;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class CreatePaymentTransaction {

    private final PaymentRepositoryPort paymentRepositoryPort;
    private final OutboxEventPort outboxEventPort;

    public CreatePaymentTransaction(
            PaymentRepositoryPort paymentRepositoryPort,
            OutboxEventPort outboxEventPort
    ) {
        this.paymentRepositoryPort = paymentRepositoryPort;
        this.outboxEventPort = outboxEventPort;
    }

    @Transactional
    public Payment create(CreatePaymentInput input) {
        Payment payment = Payment.create(
                input.customerId(),
                input.idempotencyKey(),
                Money.of(input.amount(), input.currency()),
                input.method()
        );
        Payment savedPayment = paymentRepositoryPort.save(payment);

        UUID eventId = UUID.randomUUID();
        PaymentCreatedEvent payload = PaymentCreatedEvent.from(savedPayment, eventId);
        outboxEventPort.saveEvent(EventEnvelope.v1(
                eventId,
                PaymentCreatedEvent.EVENT_TYPE,
                "PAYMENT",
                savedPayment.getId().toString(),
                payload
        ));
        return savedPayment;
    }
}
