package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.ApplyPaymentStatusUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentStatusChangedEvent;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

@Component
public class PaymentResultKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(PaymentResultKafkaConsumer.class);
    private static final TypeReference<EventEnvelope<PaymentStatusChangedEvent>> EVENT_TYPE = new TypeReference<>() {};

    private final ObjectMapper objectMapper;
    private final ApplyPaymentStatusUseCase applyPaymentStatusUseCase;
    private final Counter deadLetterEvents;

    public PaymentResultKafkaConsumer(
            ObjectMapper objectMapper,
            ApplyPaymentStatusUseCase applyPaymentStatusUseCase,
            MeterRegistry meterRegistry
    ) {
        this.objectMapper = objectMapper;
        this.applyPaymentStatusUseCase = applyPaymentStatusUseCase;
        this.deadLetterEvents = Counter.builder("payments.kafka.dlt.messages").register(meterRegistry);
    }

    @RetryableTopic(
            attempts = "${app.kafka.consumer.max-attempts:4}",
            backOff = @BackOff(delay = 1000, multiplier = 2.0, maxDelay = 10000),
            dltTopicSuffix = ".dlt"
    )
    @KafkaListener(
            topics = "${app.kafka.topics.payment-results:pymt-srv.payment-result-events}",
            groupId = "${spring.kafka.consumer.group-id:payment-state-projection}"
    )
    public void consume(String message) throws JsonProcessingException {
        EventEnvelope<PaymentStatusChangedEvent> event = objectMapper.readValue(message, EVENT_TYPE);
        applyPaymentStatusUseCase.execute(event);
    }

    @DltHandler
    public void consumeDeadLetter(
            String message,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic
    ) {
        deadLetterEvents.increment();
        log.error("Payment result moved to dead-letter topic: topic={}", topic);
    }
}
