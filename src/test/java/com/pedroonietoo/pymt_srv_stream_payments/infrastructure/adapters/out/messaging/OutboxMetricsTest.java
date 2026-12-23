package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxEventJpaEntity;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.SpringDataOutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxMetricsTest {

    @Mock
    private SpringDataOutboxRepository outboxRepository;

    private SimpleMeterRegistry meterRegistry;
    private OutboxMetrics outboxMetrics;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        outboxMetrics = new OutboxMetrics(outboxRepository, meterRegistry);
    }

    @Test
    void shouldRecordCountersTimersAndBatchSize() {
        outboxMetrics.incrementPublished();
        outboxMetrics.incrementPublished();
        outboxMetrics.incrementFailedAttempt();

        outboxMetrics.recordClaimDuration(TimeUnit.MILLISECONDS.toNanos(15));
        outboxMetrics.recordPublishDuration(TimeUnit.MILLISECONDS.toNanos(40), true);
        outboxMetrics.recordPublishDuration(TimeUnit.MILLISECONDS.toNanos(80), false);
        outboxMetrics.recordBatchSize(10);
        outboxMetrics.recordBatchSize(25);
        outboxMetrics.recordBatchSize(-1);

        Counter published = meterRegistry.find("payments.outbox.published").counter();
        Counter failed = meterRegistry.find("payments.outbox.failed.attempts").counter();
        Timer claimTimer = meterRegistry.find("payments.outbox.claim.duration").timer();
        Timer publishSuccessTimer = meterRegistry.find("payments.outbox.publish.duration")
                .tag("outcome", "success").timer();
        Timer publishFailureTimer = meterRegistry.find("payments.outbox.publish.duration")
                .tag("outcome", "failure").timer();
        DistributionSummary batchSize = meterRegistry.find("payments.outbox.batch.size").summary();

        assertNotNull(published);
        assertEquals(2.0, published.count());

        assertNotNull(failed);
        assertEquals(1.0, failed.count());

        assertNotNull(claimTimer);
        assertEquals(1L, claimTimer.count());
        assertEquals(15.0, claimTimer.totalTime(TimeUnit.MILLISECONDS), 0.001);

        assertNotNull(publishSuccessTimer);
        assertEquals(1L, publishSuccessTimer.count());
        assertEquals(40.0, publishSuccessTimer.totalTime(TimeUnit.MILLISECONDS), 0.001);

        assertNotNull(publishFailureTimer);
        assertEquals(1L, publishFailureTimer.count());
        assertEquals(80.0, publishFailureTimer.totalTime(TimeUnit.MILLISECONDS), 0.001);

        assertNotNull(batchSize);
        assertEquals(2L, batchSize.count());
        assertEquals(35.0, batchSize.totalAmount(), 0.001);
        assertEquals(25.0, batchSize.max(), 0.001);
    }

    @Test
    void shouldExposeOutboxStatusAndOldestPendingAgeGauges() {
        when(outboxRepository.countByStatus(OutboxStatus.PENDING)).thenReturn(7L);
        when(outboxRepository.countByStatus(OutboxStatus.PROCESSING)).thenReturn(3L);
        when(outboxRepository.countByStatus(OutboxStatus.FAILED)).thenReturn(2L);

        OutboxEventJpaEntity oldestEvent = mock(OutboxEventJpaEntity.class);
        when(oldestEvent.getCreatedAt()).thenReturn(Instant.now().minusSeconds(45));
        when(outboxRepository.findFirstByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING))
                .thenReturn(Optional.of(oldestEvent));

        Gauge pendingGauge = meterRegistry.find("payments.outbox.pending").gauge();
        Gauge processingGauge = meterRegistry.find("payments.outbox.processing").gauge();
        Gauge failedGauge = meterRegistry.find("payments.outbox.failed").gauge();
        Gauge oldestAgeGauge = meterRegistry.find("payments.outbox.oldest.pending.age").gauge();

        assertNotNull(pendingGauge);
        assertEquals(7.0, pendingGauge.value());

        assertNotNull(processingGauge);
        assertEquals(3.0, processingGauge.value());

        assertNotNull(failedGauge);
        assertEquals(2.0, failedGauge.value());

        assertNotNull(oldestAgeGauge);
        assertTrue(oldestAgeGauge.value() >= 44.0 && oldestAgeGauge.value() <= 50.0);
    }

    @Test
    void shouldReturnZeroForOldestPendingAgeWhenNoPendingEventsExist() {
        when(outboxRepository.findFirstByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING))
                .thenReturn(Optional.empty());

        Gauge oldestAgeGauge = meterRegistry.find("payments.outbox.oldest.pending.age").gauge();
        assertNotNull(oldestAgeGauge);
        assertEquals(0.0, oldestAgeGauge.value());
    }
}
