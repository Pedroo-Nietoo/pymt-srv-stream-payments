package com.pedroonietoo.pymt_srv_stream_payments.contract;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.ApplyPaymentStatusUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentStatusChangedEvent;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentStatus;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.messaging.PaymentResultKafkaConsumer;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.configuration.JacksonConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class PaymentResultKafkaConsumerContractTest {

    @Mock
    private ApplyPaymentStatusUseCase applyPaymentStatusUseCase;

    private SimpleMeterRegistry meterRegistry;
    private PaymentResultKafkaConsumer consumer;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new JacksonConfig().objectMapper();
        meterRegistry = new SimpleMeterRegistry();
        consumer = new PaymentResultKafkaConsumer(objectMapper, applyPaymentStatusUseCase, meterRegistry);
    }

    @Test
    @DisplayName("Consumer deserializes v1 PAYMENT_STATUS_CHANGED with unknown fields and omitted failureReason")
    void shouldConsumeForwardCompatibleStatusChangedEventWithoutFailureReason() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        String message = """
                {
                  "eventId": "%s",
                  "eventType": "PAYMENT_STATUS_CHANGED",
                  "schemaVersion": 1,
                  "aggregateType": "PAYMENT",
                  "aggregateId": "%s",
                  "occurredAt": "2026-12-23T12:30:00Z",
                  "traceId": "trace-abc-123",
                  "payload": {
                    "paymentId": "%s",
                    "status": "APPROVED",
                    "gatewayReference": "gw-999"
                  }
                }
                """.formatted(eventId, paymentId, paymentId);

        consumer.consume(message);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<EventEnvelope<PaymentStatusChangedEvent>> captor =
                ArgumentCaptor.forClass(EventEnvelope.class);
        verify(applyPaymentStatusUseCase).execute(captor.capture());

        EventEnvelope<PaymentStatusChangedEvent> envelope = captor.getValue();
        assertEquals(eventId, envelope.eventId());
        assertEquals("PAYMENT_STATUS_CHANGED", envelope.eventType());
        assertEquals(1, envelope.schemaVersion());
        assertEquals("PAYMENT", envelope.aggregateType());
        assertEquals(paymentId.toString(), envelope.aggregateId());
        assertEquals(paymentId, envelope.payload().paymentId());
        assertEquals(PaymentStatus.APPROVED, envelope.payload().status());
        assertNull(envelope.payload().failureReason());
    }

    @Test
    @DisplayName("Consumer deserializes v1 FAILED event with failureReason")
    void shouldConsumeFailedStatusChangedEventWithFailureReason() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        String message = """
                {
                  "eventId": "%s",
                  "eventType": "PAYMENT_STATUS_CHANGED",
                  "schemaVersion": 1,
                  "aggregateType": "PAYMENT",
                  "aggregateId": "%s",
                  "occurredAt": "2026-12-23T12:35:00Z",
                  "payload": {
                    "paymentId": "%s",
                    "status": "FAILED",
                    "failureReason": "CARD_DECLINED"
                  }
                }
                """.formatted(eventId, paymentId, paymentId);

        consumer.consume(message);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<EventEnvelope<PaymentStatusChangedEvent>> captor =
                ArgumentCaptor.forClass(EventEnvelope.class);
        verify(applyPaymentStatusUseCase).execute(captor.capture());

        assertEquals(PaymentStatus.FAILED, captor.getValue().payload().status());
        assertEquals("CARD_DECLINED", captor.getValue().payload().failureReason());
    }

    @Test
    @DisplayName("Consumer propagates exception when schemaVersion is unsupported (e.g. v2)")
    void shouldPropagateUnsupportedSchemaVersionToRetryAndDltPipeline() {
        UUID eventId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        String v2Message = """
                {
                  "eventId": "%s",
                  "eventType": "PAYMENT_STATUS_CHANGED",
                  "schemaVersion": 2,
                  "aggregateType": "PAYMENT",
                  "aggregateId": "%s",
                  "occurredAt": "2026-12-23T12:40:00Z",
                  "payload": {
                    "paymentId": "%s",
                    "status": "APPROVED"
                  }
                }
                """.formatted(eventId, paymentId, paymentId);

        doThrow(new IllegalArgumentException("Unsupported payment result event contract"))
                .when(applyPaymentStatusUseCase).execute(org.mockito.ArgumentMatchers.any());

        assertThrows(IllegalArgumentException.class, () -> consumer.consume(v2Message));
    }

    @Test
    @DisplayName("Consumer rejects malformed JSON before invoking use case")
    void shouldFailOnMalformedJsonPayload() {
        assertThrows(JsonProcessingException.class, () -> consumer.consume("{invalid-json"));
        verifyNoInteractions(applyPaymentStatusUseCase);
    }

    @Test
    @DisplayName("Dead-letter handler increments payments.kafka.dlt.messages counter")
    void shouldIncrementDltMetricOnDeadLetterMessage() {
        consumer.consumeDeadLetter("{}", "pymt-srv.payment-result-events.dlt");

        assertEquals(1.0, meterRegistry.counter("payments.kafka.dlt.messages").count());
    }
}
