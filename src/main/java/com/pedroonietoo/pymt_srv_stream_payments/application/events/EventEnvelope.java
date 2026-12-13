package com.pedroonietoo.pymt_srv_stream_payments.application.events;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        int schemaVersion,
        String aggregateType,
        String aggregateId,
        Instant occurredAt,
        T payload
) {
    public EventEnvelope {
        Objects.requireNonNull(eventId, "Event ID cannot be null");
        Objects.requireNonNull(eventType, "Event type cannot be null");
        Objects.requireNonNull(aggregateType, "Aggregate type cannot be null");
        Objects.requireNonNull(aggregateId, "Aggregate ID cannot be null");
        Objects.requireNonNull(occurredAt, "Occurrence time cannot be null");
        Objects.requireNonNull(payload, "Payload cannot be null");
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("Schema version must be positive");
        }
    }

    public static <T> EventEnvelope<T> v1(String eventType, String aggregateType, String aggregateId, T payload) {
        return v1(UUID.randomUUID(), eventType, aggregateType, aggregateId, payload);
    }

    public static <T> EventEnvelope<T> v1(
            UUID eventId,
            String eventType,
            String aggregateType,
            String aggregateId,
            T payload
    ) {
        return new EventEnvelope<>(eventId, eventType, 1, aggregateType, aggregateId, Instant.now(), payload);
    }
}
