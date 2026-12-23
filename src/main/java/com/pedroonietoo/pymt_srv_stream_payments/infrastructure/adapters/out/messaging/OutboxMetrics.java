package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.SpringDataOutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/**
 * Registers and records Micrometer metrics for the transactional outbox relay.
 */
@Component
public class OutboxMetrics {

    private final Counter publishedEvents;
    private final Counter failedAttempts;
    private final Timer claimDuration;
    private final Timer publishSuccessDuration;
    private final Timer publishFailureDuration;
    private final DistributionSummary batchSize;

    public OutboxMetrics(SpringDataOutboxRepository outboxRepository, MeterRegistry meterRegistry) {
        this.publishedEvents = Counter.builder("payments.outbox.published")
                .description("Total number of outbox events successfully published to Kafka")
                .register(meterRegistry);
        this.failedAttempts = Counter.builder("payments.outbox.failed.attempts")
                .description("Total number of failed outbox publish attempts")
                .register(meterRegistry);
        this.claimDuration = Timer.builder("payments.outbox.claim.duration")
                .description("Duration of claiming available outbox events from PostgreSQL")
                .publishPercentileHistogram()
                .register(meterRegistry);
        this.publishSuccessDuration = Timer.builder("payments.outbox.publish.duration")
                .description("Duration of publishing a single outbox event to Kafka and updating its status")
                .tag("outcome", "success")
                .publishPercentileHistogram()
                .register(meterRegistry);
        this.publishFailureDuration = Timer.builder("payments.outbox.publish.duration")
                .description("Duration of publishing a single outbox event to Kafka and updating its status")
                .tag("outcome", "failure")
                .publishPercentileHistogram()
                .register(meterRegistry);
        this.batchSize = DistributionSummary.builder("payments.outbox.batch.size")
                .description("Number of outbox events claimed in each non-empty relay batch")
                .register(meterRegistry);

        Gauge.builder("payments.outbox.pending", outboxRepository,
                        repository -> repository.countByStatus(OutboxStatus.PENDING))
                .description("Current number of outbox events in PENDING status")
                .register(meterRegistry);
        Gauge.builder("payments.outbox.processing", outboxRepository,
                        repository -> repository.countByStatus(OutboxStatus.PROCESSING))
                .description("Current number of outbox events in PROCESSING status")
                .register(meterRegistry);
        Gauge.builder("payments.outbox.failed", outboxRepository,
                        repository -> repository.countByStatus(OutboxStatus.FAILED))
                .description("Current number of outbox events in FAILED status")
                .register(meterRegistry);
        Gauge.builder("payments.outbox.oldest.pending.age", outboxRepository,
                        repository -> repository.findFirstByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING)
                                .map(event -> Math.max(0L, Duration.between(
                                        event.getCreatedAt(), Instant.now()).toSeconds()))
                                .orElse(0L))
                .description("Age in seconds of the oldest PENDING outbox event")
                .register(meterRegistry);
    }

    public void recordClaimDuration(long durationNanos) {
        claimDuration.record(Math.max(0L, durationNanos), TimeUnit.NANOSECONDS);
    }

    public void recordPublishDuration(long durationNanos, boolean success) {
        Timer target = success ? publishSuccessDuration : publishFailureDuration;
        target.record(Math.max(0L, durationNanos), TimeUnit.NANOSECONDS);
    }

    public void recordBatchSize(int size) {
        if (size >= 0) {
            batchSize.record(size);
        }
    }

    public void incrementPublished() {
        publishedEvents.increment();
    }

    public void incrementFailedAttempt() {
        failedAttempts.increment();
    }
}
