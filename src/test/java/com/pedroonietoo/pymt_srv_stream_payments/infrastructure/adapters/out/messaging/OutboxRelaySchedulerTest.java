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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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

    private SimpleMeterRegistry meterRegistry;
    private OutboxMetrics outboxMetrics;
    private OutboxRelayScheduler scheduler;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        outboxMetrics = new OutboxMetrics(outboxRepository, meterRegistry);
        scheduler = new OutboxRelayScheduler(
                outboxClaimService,
                outboxRepository,
                kafkaTemplate,
                outboxMetrics,
                "pymt-srv",
                3,
                5,
                4
        );
    }

    @Test
    void shouldDoNothingWhenNoPendingEvents() {
        when(outboxClaimService.claimAvailable()).thenReturn(List.of());

        scheduler.processPendingEvents();

        verify(kafkaTemplate, never()).send(any(), any(), any());
        assertEquals(1L, meterRegistry.get("payments.outbox.claim.duration").timer().count());
        assertEquals(0L, meterRegistry.get("payments.outbox.batch.size").summary().count());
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
        assertEquals(1.0, meterRegistry.get("payments.outbox.published").counter().count());
        assertEquals(1L, meterRegistry.get("payments.outbox.claim.duration").timer().count());
        assertEquals(1L, meterRegistry.get("payments.outbox.batch.size").summary().count());
        assertEquals(1.0, meterRegistry.get("payments.outbox.batch.size").summary().totalAmount());
        assertEquals(1L, meterRegistry.get("payments.outbox.publish.duration").tag("outcome", "success").timer().count());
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
        assertEquals(1.0, meterRegistry.get("payments.outbox.failed.attempts").counter().count());
        assertEquals(1L, meterRegistry.get("payments.outbox.publish.duration").tag("outcome", "failure").timer().count());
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

    @Test
    void shouldRejectNonPositiveMaxConcurrency() {
        assertThrows(IllegalArgumentException.class, () -> new OutboxRelayScheduler(
                outboxClaimService,
                outboxRepository,
                kafkaTemplate,
                outboxMetrics,
                "pymt-srv",
                3,
                5,
                0
        ));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldPublishDistinctAggregatesConcurrentlyUpToMaxConcurrency() throws Exception {
        OutboxRelayScheduler limitedScheduler = new OutboxRelayScheduler(
                outboxClaimService,
                outboxRepository,
                kafkaTemplate,
                outboxMetrics,
                "pymt-srv",
                3,
                5,
                2
        );

        List<OutboxEventJpaEntity> events = List.of(
                claimedEvent("agg-1", "PAYMENT_INITIATED"),
                claimedEvent("agg-2", "PAYMENT_INITIATED"),
                claimedEvent("agg-3", "PAYMENT_INITIATED"),
                claimedEvent("agg-4", "PAYMENT_INITIATED")
        );
        when(outboxClaimService.claimAvailable()).thenReturn(events);

        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxObserved = new AtomicInteger();
        CountDownLatch twoActive = new CountDownLatch(2);
        CompletableFuture future = mock(CompletableFuture.class);
        when(future.get(5, TimeUnit.SECONDS)).thenReturn(null);
        when(kafkaTemplate.send(any(String.class), any(String.class), any(String.class))).thenAnswer(invocation -> {
            int current = active.incrementAndGet();
            maxObserved.accumulateAndGet(current, Math::max);
            twoActive.countDown();
            twoActive.await(2, TimeUnit.SECONDS);
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(30));
            active.decrementAndGet();
            return future;
        });

        limitedScheduler.processPendingEvents();

        assertEquals(2, maxObserved.get());
        verify(outboxRepository, times(4)).save(any());
        assertTrue(events.stream().allMatch(e ->
                e.getStatus() == com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PROCESSED));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldPreserveOrderForEventsWithSameAggregateIdAndStopOnFailure() throws Exception {
        OutboxEventJpaEntity first = claimedEvent("agg-same", "PAYMENT_INITIATED");
        OutboxEventJpaEntity second = claimedEvent("agg-same", "PAYMENT_CANCELLATION_REQUESTED");
        OutboxEventJpaEntity third = claimedEvent("agg-same", "PAYMENT_FAILED");
        when(outboxClaimService.claimAvailable()).thenReturn(List.of(first, second, third));

        List<String> sentPayloads = Collections.synchronizedList(new ArrayList<>());
        CompletableFuture future = mock(CompletableFuture.class);
        when(future.get(5, TimeUnit.SECONDS)).thenReturn(null);
        when(kafkaTemplate.send(any(String.class), any(String.class), any(String.class))).thenAnswer(invocation -> {
            String payload = invocation.getArgument(2);
            sentPayloads.add(payload);
            if ("second".equals(payload)) {
                throw new RuntimeException("transient failure");
            }
            return future;
        });

        first = new OutboxEventJpaEntity(UUID.randomUUID(), "Payment", "agg-same", "PAYMENT_INITIATED", "first");
        first.claimUntil(java.time.Instant.now().plusSeconds(60));
        second = new OutboxEventJpaEntity(UUID.randomUUID(), "Payment", "agg-same", "PAYMENT_CANCELLATION_REQUESTED", "second");
        second.claimUntil(java.time.Instant.now().plusSeconds(60));
        third = new OutboxEventJpaEntity(UUID.randomUUID(), "Payment", "agg-same", "PAYMENT_FAILED", "third");
        third.claimUntil(java.time.Instant.now().plusSeconds(60));
        when(outboxClaimService.claimAvailable()).thenReturn(List.of(first, second, third));

        scheduler.processPendingEvents();

        assertEquals(List.of("first", "second"), sentPayloads);
        assertEquals(com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PROCESSED,
                first.getStatus());
        assertEquals(com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PENDING,
                second.getStatus());
        assertEquals(com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PROCESSING,
                third.getStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldPublishSequentiallyWhenMaxConcurrencyIsOne() throws Exception {
        OutboxRelayScheduler singleThreadScheduler = new OutboxRelayScheduler(
                outboxClaimService,
                outboxRepository,
                kafkaTemplate,
                outboxMetrics,
                "pymt-srv",
                3,
                5,
                1
        );
        List<OutboxEventJpaEntity> events = List.of(
                claimedEvent("agg-1", "PAYMENT_INITIATED"),
                claimedEvent("agg-2", "PAYMENT_INITIATED")
        );
        when(outboxClaimService.claimAvailable()).thenReturn(events);
        CompletableFuture future = mock(CompletableFuture.class);
        when(future.get(5, TimeUnit.SECONDS)).thenReturn(null);
        when(kafkaTemplate.send(any(String.class), any(String.class), any(String.class))).thenReturn(future);

        singleThreadScheduler.processPendingEvents();

        verify(outboxRepository, times(2)).save(any());
        assertTrue(events.stream().allMatch(e ->
                e.getStatus() == com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PROCESSED));
    }

    @Test
    void shouldExposeOutboxGauges() {
        when(outboxRepository.countByStatus(com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PENDING))
                .thenReturn(4L);
        when(outboxRepository.countByStatus(com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PROCESSING))
                .thenReturn(1L);
        when(outboxRepository.countByStatus(com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.FAILED))
                .thenReturn(2L);
        OutboxEventJpaEntity pendingEvent = claimedEvent();
        when(outboxRepository.findFirstByStatusOrderByCreatedAtAsc(
                com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PENDING))
                .thenReturn(java.util.Optional.of(pendingEvent));

        assertEquals(4.0, meterRegistry.get("payments.outbox.pending").gauge().value());
        assertEquals(1.0, meterRegistry.get("payments.outbox.processing").gauge().value());
        assertEquals(2.0, meterRegistry.get("payments.outbox.failed").gauge().value());
        assertTrue(meterRegistry.get("payments.outbox.oldest.pending.age").gauge().value() >= 0.0);

        when(outboxRepository.findFirstByStatusOrderByCreatedAtAsc(
                com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus.PENDING))
                .thenReturn(java.util.Optional.empty());
        assertEquals(0.0, meterRegistry.get("payments.outbox.oldest.pending.age").gauge().value());
    }

    private OutboxEventJpaEntity claimedEvent() {
        return claimedEvent("id-123", "PAYMENT_INITIATED");
    }

    private OutboxEventJpaEntity claimedEvent(String aggregateId, String eventType) {
        OutboxEventJpaEntity event = new OutboxEventJpaEntity(
                UUID.randomUUID(), "Payment", aggregateId, eventType, "{}"
        );
        event.claimUntil(java.time.Instant.now().plusSeconds(60));
        return event;
    }
}
