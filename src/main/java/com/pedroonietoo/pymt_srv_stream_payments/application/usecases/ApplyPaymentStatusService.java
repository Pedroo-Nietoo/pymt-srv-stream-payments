package com.pedroonietoo.pymt_srv_stream_payments.application.usecases;

import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.ApplyPaymentStatusUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.PaymentRepositoryPort;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.ProcessedEventPort;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentStatusChangedEvent;
import com.pedroonietoo.pymt_srv_stream_payments.domain.exceptions.PaymentNotFoundException;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class ApplyPaymentStatusService implements ApplyPaymentStatusUseCase {

    private static final Logger log = LoggerFactory.getLogger(ApplyPaymentStatusService.class);

    private final PaymentRepositoryPort paymentRepositoryPort;
    private final ProcessedEventPort processedEventPort;

    public ApplyPaymentStatusService(
            PaymentRepositoryPort paymentRepositoryPort,
            ProcessedEventPort processedEventPort
    ) {
        this.paymentRepositoryPort = paymentRepositoryPort;
        this.processedEventPort = processedEventPort;
    }

    @Override
    @Transactional
    public void execute(EventEnvelope<PaymentStatusChangedEvent> event) {
        if (event.schemaVersion() != 1
                || !"PAYMENT_STATUS_CHANGED".equals(event.eventType())
                || !"PAYMENT".equals(event.aggregateType())) {
            throw new IllegalArgumentException("Unsupported payment result event contract");
        }

        PaymentStatusChangedEvent payload = event.payload();
        if (!event.aggregateId().equals(payload.paymentId().toString())) {
            throw new IllegalArgumentException("Event aggregate ID does not match payment ID");
        }
        if (!processedEventPort.registerIfNew(
                event.eventId(), event.eventType(), event.aggregateId(), Instant.now())) {
            log.debug("Ignoring duplicate payment result: eventId={}, paymentId={}",
                    event.eventId(), payload.paymentId());
            return;
        }

        Payment payment = paymentRepositoryPort.findById(payload.paymentId())
                .orElseThrow(() -> new PaymentNotFoundException(payload.paymentId()));

        switch (payload.status()) {
            case PROCESSING -> payment.markAsProcessing();
            case APPROVED -> payment.approve();
            case FAILED -> payment.fail(payload.failureReason());
            case CANCELLED -> payment.cancel();
            case PENDING, CANCELLATION_REQUESTED ->
                    throw new IllegalArgumentException("Result event cannot move payment to " + payload.status());
        }
        paymentRepositoryPort.save(payment);
        log.info("Applied payment result: eventId={}, paymentId={}, status={}",
                event.eventId(), payment.getId(), payment.getStatus());
    }
}
