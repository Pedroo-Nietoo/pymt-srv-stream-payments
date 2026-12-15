package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxEventJpaEntity;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.SpringDataOutboxRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxRelaySchedulerTest {

    @Mock
    private OutboxClaimService outboxClaimService;

    @Mock
    private SpringDataOutboxRepository outboxRepository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private OutboxRelayScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new OutboxRelayScheduler(
                outboxClaimService,
                outboxRepository,
                kafkaTemplate,
                new SimpleMeterRegistry(),
                "pymt-srv",
                3,
                5
        );
    }

    @Test
    void shouldDoNothingWhenNoPendingEvents() {
        when(outboxClaimService.claimAvailable()).thenReturn(List.of());

        scheduler.processPendingEvents();

        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldPublishAndMarkAsProcessedWhenKafkaSucceeds() throws Exception {
        OutboxEventJpaEntity event = claimedEvent();
        when(outboxClaimService.claimAvailable()).thenReturn(List.of(event));

        CompletableFuture future = mock(CompletableFuture.class);
        when(future.get(5, TimeUnit.SECONDS)).thenReturn(null);
        when(kafkaTemplate.send("pymt-srv.payment-events", "id-123", "{}")).thenReturn(future);

        scheduler.processPendingEvents();

        verify(kafkaTemplate).send("pymt-srv.payment-events", "id-123", "{}");
        verify(outboxRepository).save(event);
        assertEquals(com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PROCESSED,
                event.getStatus());
    }

    @Test
    void shouldRegisterFailedAttemptWhenKafkaThrowsException() {
        OutboxEventJpaEntity event = claimedEvent();
        when(outboxClaimService.claimAvailable()).thenReturn(List.of(event));
        when(kafkaTemplate.send(any(), any(), any())).thenThrow(new RuntimeException("Kafka down"));

        scheduler.processPendingEvents();

        verify(outboxRepository).save(event);
        assertEquals(1, event.getAttempts());
        assertEquals(com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PENDING,
                event.getStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldPropagateRequestIdHeaderWhenPresent() throws Exception {
        OutboxEventJpaEntity event = claimedEvent();
        event.setRequestId("req-abc-123");
        when(outboxClaimService.claimAvailable()).thenReturn(List.of(event));

        CompletableFuture future = mock(CompletableFuture.class);
        when(future.get(5, TimeUnit.SECONDS)).thenReturn(null);
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(future);

        scheduler.processPendingEvents();

        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(captor.capture());
        ProducerRecord<String, String> sent = captor.getValue();
        assertEquals("pymt-srv.payment-events", sent.topic());
        assertEquals("id-123", sent.key());
        assertEquals("req-abc-123",
                new String(sent.headers().lastHeader("X-Request-ID").value(), StandardCharsets.UTF_8));
    }

    private OutboxEventJpaEntity claimedEvent() {
        OutboxEventJpaEntity event = new OutboxEventJpaEntity(
                UUID.randomUUID(), "Payment", "id-123", "PAYMENT_INITIATED", "{}"
        );
        event.claimUntil(java.time.Instant.now().plusSeconds(60));
        return event;
    }
}
