package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxPersistenceAdapterTest {

    @Mock
    private SpringDataOutboxRepository outboxRepository;

    @Mock
    private ObjectMapper objectMapper;

    @InjectMocks
    private OutboxPersistenceAdapter adapter;

    @Test
    void shouldStoreEnvelopeIdAndVersionedPayload() throws Exception {
        UUID eventId = UUID.randomUUID();
        EventEnvelope<String> event = EventEnvelope.v1(
                eventId, "PAYMENT_INITIATED", "PAYMENT", "payment-1", "payload"
        );
        when(objectMapper.writeValueAsString(event)).thenReturn("{\"eventId\":\"" + eventId + "\"}");

        adapter.saveEvent(event);

        var savedEvent = org.mockito.ArgumentCaptor.forClass(OutboxEventJpaEntity.class);
        verify(outboxRepository).save(savedEvent.capture());
        assertEquals(eventId, savedEvent.getValue().getId());
        assertEquals("PAYMENT_INITIATED", savedEvent.getValue().getEventType());
        assertEquals("{\"eventId\":\"" + eventId + "\"}", savedEvent.getValue().getPayload());
    }

    @Test
    void shouldThrowExceptionWhenSerializationFails() throws Exception {
        EventEnvelope<String> event = EventEnvelope.v1("PAYMENT_INITIATED", "PAYMENT", "payment-1", "payload");
        when(objectMapper.writeValueAsString(event)).thenThrow(org.mockito.Mockito.mock(JsonProcessingException.class));

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> adapter.saveEvent(event));

        assertEquals("Failed to serialize outbox event payload", exception.getMessage());
    }
}
