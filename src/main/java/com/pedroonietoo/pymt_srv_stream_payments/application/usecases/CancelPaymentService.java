package com.pedroonietoo.pymt_srv_stream_payments.application.usecases;

import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CancelPaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.OutboxEventPort;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.PaymentRepositoryPort;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentCancellationRequestedEvent;
import com.pedroonietoo.pymt_srv_stream_payments.domain.exceptions.PaymentNotFoundException;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class CancelPaymentService implements CancelPaymentUseCase {

    private final PaymentRepositoryPort paymentRepositoryPort;
    private final OutboxEventPort outboxEventPort;

    public CancelPaymentService(
            PaymentRepositoryPort paymentRepositoryPort,
            OutboxEventPort outboxEventPort
    ) {
        this.paymentRepositoryPort = paymentRepositoryPort;
        this.outboxEventPort = outboxEventPort;
    }

    @Override
    @Transactional
    public Payment execute(UUID paymentId, String customerId) {
        Payment payment = paymentRepositoryPort.findByIdAndCustomerId(paymentId, customerId)
                .orElseThrow(() -> new PaymentNotFoundException(paymentId));

        if (payment.getStatus() == com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentStatus.CANCELLATION_REQUESTED) {
            return payment;
        }

        payment.requestCancellation();
        Payment savedPayment = paymentRepositoryPort.save(payment);
        Payment targetPayment = savedPayment != null ? savedPayment : payment;
        outboxEventPort.saveEvent(EventEnvelope.v1(
                PaymentCancellationRequestedEvent.EVENT_TYPE,
                "PAYMENT",
                String.valueOf(targetPayment.getId()),
                PaymentCancellationRequestedEvent.from(targetPayment)
        ));
        return targetPayment;
    }
}
