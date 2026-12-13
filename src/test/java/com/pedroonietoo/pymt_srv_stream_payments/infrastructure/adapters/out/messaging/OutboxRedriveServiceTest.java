package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxEventJpaEntity;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.SpringDataOutboxRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxRedriveServiceTest {

    @Mock
    private SpringDataOutboxRepository outboxRepository;

    @InjectMocks
    private OutboxRedriveService service;

    @Test
    void shouldRedriveFailedEvent() {
        UUID eventId = UUID.randomUUID();
        var event = new OutboxEventJpaEntity(eventId, "PAYMENT", "payment-1", "PAYMENT_INITIATED", "{}");
        event.registerFailedAttempt(1, "Kafka unavailable");
        when(outboxRepository.findById(eventId)).thenReturn(Optional.of(event));

        service.redrive(eventId);

        assertEquals(OutboxStatus.PENDING, event.getStatus());
        assertEquals(1, event.getRedriveCount());
    }

    @Test
    void shouldFailWhenEventDoesNotExist() {
        UUID eventId = UUID.randomUUID();
        when(outboxRepository.findById(eventId)).thenReturn(Optional.empty());

        assertThrows(OutboxEventNotFoundException.class, () -> service.redrive(eventId));
    }
}
