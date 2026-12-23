package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxEventJpaEntity;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.SpringDataOutboxRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "app.outbox.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxClaimService outboxClaimService;
    private final SpringDataOutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final String topicPrefix;
    private final int maxAttempts;
    private final long kafkaTimeoutSeconds;
    private final int maxConcurrency;
    private final OutboxMetrics outboxMetrics;

    public OutboxRelayScheduler(
            OutboxClaimService outboxClaimService,
            SpringDataOutboxRepository outboxRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            OutboxMetrics outboxMetrics,
            @Value("${app.kafka.topic-prefix:pymt-srv}") String topicPrefix,
            @Value("${app.outbox.max-attempts:3}") int maxAttempts,
            @Value("${app.outbox.kafka-timeout-seconds:5}") long kafkaTimeoutSeconds,
            @Value("${app.outbox.max-concurrency:10}") int maxConcurrency
    ) {
        if (maxConcurrency < 1) {
            throw new IllegalArgumentException("app.outbox.max-concurrency must be at least 1");
        }
        this.outboxClaimService = outboxClaimService;
        this.outboxRepository = outboxRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.outboxMetrics = outboxMetrics;
        this.topicPrefix = topicPrefix;
        this.maxAttempts = maxAttempts;
        this.kafkaTimeoutSeconds = kafkaTimeoutSeconds;
        this.maxConcurrency = maxConcurrency;
    }

    @Scheduled(fixedDelayString = "${app.outbox.polling-interval-ms:500}")
    public void processPendingEvents() {
        long claimStartNanos = System.nanoTime();
        List<OutboxEventJpaEntity> claimedEvents = outboxClaimService.claimAvailable();
        outboxMetrics.recordClaimDuration(System.nanoTime() - claimStartNanos);
        if (claimedEvents.isEmpty()) {
            return;
        }

        outboxMetrics.recordBatchSize(claimedEvents.size());
        log.debug("Claimed {} outbox event(s) to publish", claimedEvents.size());
        Map<String, List<OutboxEventJpaEntity>> eventsByAggregate = groupByAggregate(claimedEvents);

        if (eventsByAggregate.size() == 1 || maxConcurrency == 1) {
            eventsByAggregate.values().forEach(this::publishAggregateEvents);
            return;
        }

        Semaphore concurrencyLimiter = new Semaphore(maxConcurrency);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>(eventsByAggregate.size());
            for (List<OutboxEventJpaEntity> aggregateEvents : eventsByAggregate.values()) {
                futures.add(executor.submit(() -> {
                    concurrencyLimiter.acquireUninterruptibly();
                    try {
                        publishAggregateEvents(aggregateEvents);
                    } finally {
                        concurrencyLimiter.release();
                    }
                }));
            }
            awaitAll(futures);
        }
    }

    private Map<String, List<OutboxEventJpaEntity>> groupByAggregate(List<OutboxEventJpaEntity> claimedEvents) {
        Map<String, List<OutboxEventJpaEntity>> grouped = new LinkedHashMap<>();
        for (OutboxEventJpaEntity event : claimedEvents) {
            String key = event.getAggregateType() + ":" + event.getAggregateId();
            grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(event);
        }
        return grouped;
    }

    private void publishAggregateEvents(List<OutboxEventJpaEntity> aggregateEvents) {
        for (OutboxEventJpaEntity event : aggregateEvents) {
            if (!publishSingleEvent(event)) {
                break;
            }
        }
    }

    private void awaitAll(List<Future<?>> futures) {
        for (Future<?> future : futures) {
            try {
                future.get();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                log.warn("Interrupted while waiting for outbox relay batch completion", exception);
                return;
            } catch (ExecutionException exception) {
                log.error("Unexpected error during concurrent outbox publish", exception.getCause());
            }
        }
    }

    private boolean publishSingleEvent(OutboxEventJpaEntity event) {
        String topic = buildTopicName(event.getAggregateType());
        String requestId = event.getRequestId();
        boolean hasRequestId = requestId != null && !requestId.isBlank();

        if (hasRequestId) {
            MDC.put("requestId", requestId);
        }

        long publishStartNanos = System.nanoTime();
        try {
            if (hasRequestId) {
                ProducerRecord<String, String> producerRecord = new ProducerRecord<>(
                        topic, event.getAggregateId(), event.getPayload());
                producerRecord.headers().add("X-Request-ID", requestId.getBytes(StandardCharsets.UTF_8));
                kafkaTemplate.send(producerRecord).get(kafkaTimeoutSeconds, TimeUnit.SECONDS);
            } else {
                kafkaTemplate.send(topic, event.getAggregateId(), event.getPayload())
                        .get(kafkaTimeoutSeconds, TimeUnit.SECONDS);
            }

            event.markAsProcessed();
            outboxRepository.save(event);
            outboxMetrics.incrementPublished();
            outboxMetrics.recordPublishDuration(System.nanoTime() - publishStartNanos, true);

            log.info("Outbox event published: id={}, topic={}, key={}, type={}",
                    event.getId(), topic, event.getAggregateId(), event.getEventType());
            return true;
        } catch (Exception exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            event.registerFailedAttempt(maxAttempts, exception.toString());
            outboxRepository.save(event);
            outboxMetrics.incrementFailedAttempt();
            outboxMetrics.recordPublishDuration(System.nanoTime() - publishStartNanos, false);

            log.error("Outbox publish failed: id={}, attempt={}/{}, status={}",
                    event.getId(), event.getAttempts(), maxAttempts, event.getStatus(), exception);
            return false;
        } finally {
            if (hasRequestId) {
                MDC.remove("requestId");
            }
        }
    }

    private String buildTopicName(String aggregateType) {
        return topicPrefix + "." + aggregateType.toLowerCase() + "-events";
    }
}
