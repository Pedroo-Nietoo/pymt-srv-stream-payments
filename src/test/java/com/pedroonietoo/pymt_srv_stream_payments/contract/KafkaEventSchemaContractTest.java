package com.pedroonietoo.pymt_srv_stream_payments.contract;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.exc.ValueInstantiationException;
import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentCancellationRequestedEvent;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentCreatedEvent;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentStatusChangedEvent;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Money;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentMethod;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentStatus;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.configuration.JacksonConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KafkaEventSchemaContractTest {

    private final ObjectMapper objectMapper = new JacksonConfig().objectMapper();

    @Test
    @DisplayName("JacksonConfig ObjectMapper preserves ISO-8601 dates and ignores unknown fields for forward compatibility")
    void shouldConfigureObjectMapperForSchemaCompatibility() {
        assertFalse(objectMapper.isEnabled(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS));
        assertFalse(objectMapper.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES));
    }

    @Nested
    @DisplayName("PAYMENT_INITIATED (v1) contract")
    class PaymentInitiatedContract {

        private static final TypeReference<EventEnvelope<PaymentCreatedEvent>> ENVELOPE_TYPE = new TypeReference<>() {};

        @Test
        void shouldSerializeV1EnvelopeWithExpectedSchemaAndIsoTimestamp() throws Exception {
            Payment payment = Payment.create(
                    "cust-123",
                    "idemp-initiated-1",
                    Money.of(new BigDecimal("199.90"), "BRL"),
                    PaymentMethod.PIX
            );
            UUID eventId = UUID.randomUUID();
            PaymentCreatedEvent payload = PaymentCreatedEvent.from(payment, eventId);
            EventEnvelope<PaymentCreatedEvent> envelope = EventEnvelope.v1(
                    eventId,
                    PaymentCreatedEvent.EVENT_TYPE,
                    "PAYMENT",
                    payment.getId().toString(),
                    payload
            );

            String json = objectMapper.writeValueAsString(envelope);
            JsonNode root = objectMapper.readTree(json);

            assertEquals(eventId.toString(), root.get("eventId").asText());
            assertEquals("PAYMENT_INITIATED", root.get("eventType").asText());
            assertEquals(1, root.get("schemaVersion").asInt());
            assertEquals("PAYMENT", root.get("aggregateType").asText());
            assertEquals(payment.getId().toString(), root.get("aggregateId").asText());
            assertTrue(root.get("occurredAt").isTextual(), "occurredAt must be serialized as ISO-8601 string");

            JsonNode payloadNode = root.get("payload");
            assertEquals(eventId.toString(), payloadNode.get("eventId").asText());
            assertEquals(payment.getId().toString(), payloadNode.get("paymentId").asText());
            assertEquals("cust-123", payloadNode.get("customerId").asText());
            assertEquals("idemp-initiated-1", payloadNode.get("idempotencyKey").asText());
            assertEquals(0, new BigDecimal("199.90").compareTo(payloadNode.get("amount").decimalValue()));
            assertEquals("BRL", payloadNode.get("currency").asText());
            assertEquals("PIX", payloadNode.get("method").asText());
            assertEquals("PENDING", payloadNode.get("status").asText());
            assertTrue(payloadNode.get("occurredAt").isTextual());
        }

        @Test
        void shouldDeserializeForwardCompatiblePayloadWithUnknownFields() throws Exception {
            UUID eventId = UUID.randomUUID();
            UUID paymentId = UUID.randomUUID();
            String jsonWithExtraFields = """
                    {
                      "eventId": "%s",
                      "eventType": "PAYMENT_INITIATED",
                      "schemaVersion": 1,
                      "aggregateType": "PAYMENT",
                      "aggregateId": "%s",
                      "occurredAt": "2026-12-23T12:00:00Z",
                      "traceparent": "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
                      "producerVersion": "2.1.0",
                      "payload": {
                        "eventId": "%s",
                        "paymentId": "%s",
                        "customerId": "cust-999",
                        "idempotencyKey": "idemp-999",
                        "amount": 500.25,
                        "currency": "USD",
                        "method": "CREDIT_CARD",
                        "status": "PENDING",
                        "occurredAt": "2026-12-23T12:00:00Z",
                        "merchantName": "Acme Store",
                        "metadata": {
                          "channel": "mobile-ios"
                        }
                      }
                    }
                    """.formatted(eventId, paymentId, eventId, paymentId);

            EventEnvelope<PaymentCreatedEvent> deserialized = objectMapper.readValue(jsonWithExtraFields, ENVELOPE_TYPE);

            assertEquals(eventId, deserialized.eventId());
            assertEquals("PAYMENT_INITIATED", deserialized.eventType());
            assertEquals(1, deserialized.schemaVersion());
            assertEquals("PAYMENT", deserialized.aggregateType());
            assertEquals(paymentId.toString(), deserialized.aggregateId());
            assertEquals(Instant.parse("2026-12-23T12:00:00Z"), deserialized.occurredAt());
            assertEquals(paymentId, deserialized.payload().paymentId());
            assertEquals("cust-999", deserialized.payload().customerId());
            assertEquals(new BigDecimal("500.25"), deserialized.payload().amount());
            assertEquals("USD", deserialized.payload().currency());
            assertEquals(PaymentMethod.CREDIT_CARD, deserialized.payload().method());
            assertEquals(PaymentStatus.PENDING, deserialized.payload().status());
        }

        @Test
        void shouldAllowOptionalPayloadFieldsWhenOmittedInMinimalProducerPayload() throws Exception {
            UUID eventId = UUID.randomUUID();
            UUID paymentId = UUID.randomUUID();
            String minimalPayloadJson = """
                    {
                      "eventId": "%s",
                      "eventType": "PAYMENT_INITIATED",
                      "schemaVersion": 1,
                      "aggregateType": "PAYMENT",
                      "aggregateId": "%s",
                      "occurredAt": "2026-12-23T12:00:00Z",
                      "payload": {
                        "paymentId": "%s",
                        "customerId": "cust-min",
                        "idempotencyKey": "idemp-min",
                        "amount": 10.00,
                        "currency": "BRL",
                        "method": "BOLETO",
                        "status": "PENDING"
                      }
                    }
                    """.formatted(eventId, paymentId, paymentId);

            EventEnvelope<PaymentCreatedEvent> deserialized = objectMapper.readValue(minimalPayloadJson, ENVELOPE_TYPE);

            assertNull(deserialized.payload().eventId());
            assertNull(deserialized.payload().occurredAt());
            assertEquals(paymentId, deserialized.payload().paymentId());
        }
    }

    @Nested
    @DisplayName("PAYMENT_CANCELLATION_REQUESTED (v1) contract")
    class PaymentCancellationRequestedContract {

        private static final TypeReference<EventEnvelope<PaymentCancellationRequestedEvent>> ENVELOPE_TYPE =
                new TypeReference<>() {};

        @Test
        void shouldSerializeV1EnvelopeWithExpectedSchema() throws Exception {
            Payment payment = Payment.create(
                    "cust-cancel",
                    "idemp-cancel-1",
                    Money.of(new BigDecimal("75.00"), "BRL"),
                    PaymentMethod.DEBIT_CARD
            );
            payment.requestCancellation();
            EventEnvelope<PaymentCancellationRequestedEvent> envelope = EventEnvelope.v1(
                    PaymentCancellationRequestedEvent.EVENT_TYPE,
                    "PAYMENT",
                    payment.getId().toString(),
                    PaymentCancellationRequestedEvent.from(payment)
            );

            String json = objectMapper.writeValueAsString(envelope);
            JsonNode root = objectMapper.readTree(json);

            assertNotNull(root.get("eventId").asText());
            assertEquals("PAYMENT_CANCELLATION_REQUESTED", root.get("eventType").asText());
            assertEquals(1, root.get("schemaVersion").asInt());
            assertEquals("PAYMENT", root.get("aggregateType").asText());
            assertEquals(payment.getId().toString(), root.get("aggregateId").asText());
            assertTrue(root.get("occurredAt").isTextual());

            JsonNode payloadNode = root.get("payload");
            assertEquals(payment.getId().toString(), payloadNode.get("paymentId").asText());
            assertEquals("cust-cancel", payloadNode.get("customerId").asText());
            assertEquals("idemp-cancel-1", payloadNode.get("idempotencyKey").asText());
        }

        @Test
        void shouldDeserializeForwardCompatiblePayloadWithUnknownFields() throws Exception {
            UUID eventId = UUID.randomUUID();
            UUID paymentId = UUID.randomUUID();
            String jsonWithExtraFields = """
                    {
                      "eventId": "%s",
                      "eventType": "PAYMENT_CANCELLATION_REQUESTED",
                      "schemaVersion": 1,
                      "aggregateType": "PAYMENT",
                      "aggregateId": "%s",
                      "occurredAt": "2026-12-23T12:05:00Z",
                      "sourceService": "pymt-srv-stream-payments",
                      "payload": {
                        "paymentId": "%s",
                        "customerId": "cust-cancel",
                        "idempotencyKey": "idemp-cancel-1",
                        "cancellationReason": "CUSTOMER_REQUESTED",
                        "requestedBy": "user-42"
                      }
                    }
                    """.formatted(eventId, paymentId, paymentId);

            EventEnvelope<PaymentCancellationRequestedEvent> deserialized =
                    objectMapper.readValue(jsonWithExtraFields, ENVELOPE_TYPE);

            assertEquals(eventId, deserialized.eventId());
            assertEquals("PAYMENT_CANCELLATION_REQUESTED", deserialized.eventType());
            assertEquals(1, deserialized.schemaVersion());
            assertEquals(paymentId, deserialized.payload().paymentId());
            assertEquals("cust-cancel", deserialized.payload().customerId());
            assertEquals("idemp-cancel-1", deserialized.payload().idempotencyKey());
        }
    }

    @Nested
    @DisplayName("PAYMENT_STATUS_CHANGED (v1) contract")
    class PaymentStatusChangedContract {

        private static final TypeReference<EventEnvelope<PaymentStatusChangedEvent>> ENVELOPE_TYPE =
                new TypeReference<>() {};

        @Test
        void shouldDeserializeApprovedEventWhenOptionalFailureReasonIsOmitted() throws Exception {
            UUID eventId = UUID.randomUUID();
            UUID paymentId = UUID.randomUUID();
            String jsonWithoutFailureReason = """
                    {
                      "eventId": "%s",
                      "eventType": "PAYMENT_STATUS_CHANGED",
                      "schemaVersion": 1,
                      "aggregateType": "PAYMENT",
                      "aggregateId": "%s",
                      "occurredAt": "2026-12-23T12:10:00Z",
                      "payload": {
                        "paymentId": "%s",
                        "status": "APPROVED"
                      }
                    }
                    """.formatted(eventId, paymentId, paymentId);

            EventEnvelope<PaymentStatusChangedEvent> deserialized =
                    objectMapper.readValue(jsonWithoutFailureReason, ENVELOPE_TYPE);

            assertEquals(eventId, deserialized.eventId());
            assertEquals("PAYMENT_STATUS_CHANGED", deserialized.eventType());
            assertEquals(1, deserialized.schemaVersion());
            assertEquals("PAYMENT", deserialized.aggregateType());
            assertEquals(paymentId.toString(), deserialized.aggregateId());
            assertEquals(paymentId, deserialized.payload().paymentId());
            assertEquals(PaymentStatus.APPROVED, deserialized.payload().status());
            assertNull(deserialized.payload().failureReason());
        }

        @Test
        void shouldDeserializeFailedEventWithFailureReasonAndUnknownFields() throws Exception {
            UUID eventId = UUID.randomUUID();
            UUID paymentId = UUID.randomUUID();
            String jsonWithUnknownFields = """
                    {
                      "eventId": "%s",
                      "eventType": "PAYMENT_STATUS_CHANGED",
                      "schemaVersion": 1,
                      "aggregateType": "PAYMENT",
                      "aggregateId": "%s",
                      "occurredAt": "2026-12-23T12:15:00Z",
                      "correlationId": "corr-987",
                      "payload": {
                        "paymentId": "%s",
                        "status": "FAILED",
                        "failureReason": "INSUFFICIENT_FUNDS",
                        "gatewayTransactionId": "gw-tx-12345",
                        "gatewayCode": "51"
                      }
                    }
                    """.formatted(eventId, paymentId, paymentId);

            EventEnvelope<PaymentStatusChangedEvent> deserialized =
                    objectMapper.readValue(jsonWithUnknownFields, ENVELOPE_TYPE);

            assertEquals(PaymentStatus.FAILED, deserialized.payload().status());
            assertEquals("INSUFFICIENT_FUNDS", deserialized.payload().failureReason());
        }
    }

    @Nested
    @DisplayName("Envelope invariants and schema versioning")
    class EnvelopeVersioningAndInvariants {

        private static final TypeReference<EventEnvelope<PaymentStatusChangedEvent>> ENVELOPE_TYPE =
                new TypeReference<>() {};

        @ParameterizedTest
        @ValueSource(strings = {
                """
                {
                  "eventType": "PAYMENT_STATUS_CHANGED",
                  "schemaVersion": 1,
                  "aggregateType": "PAYMENT",
                  "aggregateId": "p-1",
                  "occurredAt": "2026-12-23T12:00:00Z",
                  "payload": {"paymentId": "11111111-1111-1111-1111-111111111111", "status": "APPROVED"}
                }
                """,
                """
                {
                  "eventId": "22222222-2222-2222-2222-222222222222",
                  "schemaVersion": 1,
                  "aggregateType": "PAYMENT",
                  "aggregateId": "p-1",
                  "occurredAt": "2026-12-23T12:00:00Z",
                  "payload": {"paymentId": "11111111-1111-1111-1111-111111111111", "status": "APPROVED"}
                }
                """,
                """
                {
                  "eventId": "22222222-2222-2222-2222-222222222222",
                  "eventType": "PAYMENT_STATUS_CHANGED",
                  "schemaVersion": 1,
                  "aggregateId": "p-1",
                  "occurredAt": "2026-12-23T12:00:00Z",
                  "payload": {"paymentId": "11111111-1111-1111-1111-111111111111", "status": "APPROVED"}
                }
                """,
                """
                {
                  "eventId": "22222222-2222-2222-2222-222222222222",
                  "eventType": "PAYMENT_STATUS_CHANGED",
                  "schemaVersion": 1,
                  "aggregateType": "PAYMENT",
                  "occurredAt": "2026-12-23T12:00:00Z",
                  "payload": {"paymentId": "11111111-1111-1111-1111-111111111111", "status": "APPROVED"}
                }
                """,
                """
                {
                  "eventId": "22222222-2222-2222-2222-222222222222",
                  "eventType": "PAYMENT_STATUS_CHANGED",
                  "schemaVersion": 1,
                  "aggregateType": "PAYMENT",
                  "aggregateId": "p-1",
                  "payload": {"paymentId": "11111111-1111-1111-1111-111111111111", "status": "APPROVED"}
                }
                """,
                """
                {
                  "eventId": "22222222-2222-2222-2222-222222222222",
                  "eventType": "PAYMENT_STATUS_CHANGED",
                  "schemaVersion": 1,
                  "aggregateType": "PAYMENT",
                  "aggregateId": "p-1",
                  "occurredAt": "2026-12-23T12:00:00Z"
                }
                """
        })
        void shouldRejectEnvelopeWhenRequiredMetadataIsMissing(String invalidJson) {
            ValueInstantiationException exception = assertThrows(
                    ValueInstantiationException.class,
                    () -> objectMapper.readValue(invalidJson, ENVELOPE_TYPE)
            );
            assertInstanceOf(NullPointerException.class, exception.getCause());
        }

        @Test
        void shouldRejectEnvelopeWhenSchemaVersionIsMissingOrNonPositive() {
            String missingSchemaVersion = """
                    {
                      "eventId": "22222222-2222-2222-2222-222222222222",
                      "eventType": "PAYMENT_STATUS_CHANGED",
                      "aggregateType": "PAYMENT",
                      "aggregateId": "11111111-1111-1111-1111-111111111111",
                      "occurredAt": "2026-12-23T12:00:00Z",
                      "payload": {"paymentId": "11111111-1111-1111-1111-111111111111", "status": "APPROVED"}
                    }
                    """;

            ValueInstantiationException exception = assertThrows(
                    ValueInstantiationException.class,
                    () -> objectMapper.readValue(missingSchemaVersion, ENVELOPE_TYPE)
            );
            assertInstanceOf(IllegalArgumentException.class, exception.getCause());
            assertEquals("Schema version must be positive", exception.getCause().getMessage());
        }
    }
}
