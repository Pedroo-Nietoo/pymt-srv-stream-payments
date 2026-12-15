package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxEventJpaEntity;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.SpringDataOutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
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
import java.util.List;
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
    private final Counter publishedEvents;
    private final Counter failedAttempts;

    public OutboxRelayScheduler(
            OutboxClaimService outboxClaimService,
            SpringDataOutboxRepository outboxRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            MeterRegistry meterRegistry,
            @Value("${app.kafka.topic-prefix:pymt-srv}") String topicPrefix,
            @Value("${app.outbox.max-attempts:3}") int maxAttempts,
            @Value("${app.outbox.kafka-timeout-seconds:5}") long kafkaTimeoutSeconds
    ) {
        this.outboxClaimService = outboxClaimService;
        this.outboxRepository = outboxRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.topicPrefix = topicPrefix;
        this.maxAttempts = maxAttempts;
        this.kafkaTimeoutSeconds = kafkaTimeoutSeconds;
        this.publishedEvents = Counter.builder("payments.outbox.published").register(meterRegistry);
        this.failedAttempts = Counter.builder("payments.outbox.failed.attempts").register(meterRegistry);
        Gauge.builder("payments.outbox.pending", outboxRepository, repository ->
                        repository.countByStatus(OutboxStatus.PENDING))
                .register(meterRegistry);
        Gauge.builder("payments.outbox.failed", outboxRepository, repository ->
                        repository.countByStatus(OutboxStatus.FAILED))
                .register(meterRegistry);
        Gauge.builder("payments.outbox.oldest.pending.age", outboxRepository, repository ->
                        repository.findFirstByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING)
                                .map(event -> Math.max(0, java.time.Duration.between(
                                        event.getCreatedAt(), java.time.Instant.now()).toSeconds()))
                                .orElse(0L))
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${app.outbox.polling-interval-ms:1000}")
    public void processPendingEvents() {
        List<OutboxEventJpaEntity> claimedEvents = outboxClaimService.claimAvailable();
        if (claimedEvents.isEmpty()) {
            return;
        }

        log.debug("Claimed {} outbox event(s) to publish", claimedEvents.size());
        claimedEvents.forEach(this::publishSingleEvent);
    }

    private void publishSingleEvent(OutboxEventJpaEntity event) {
        String topic = buildTopicName(event.getAggregateType());
        String requestId = event.getRequestId();
        boolean hasRequestId = requestId != null && !requestId.isBlank();

        if (hasRequestId) {
            MDC.put("requestId", requestId);
        }

        try {
            if (hasRequestId) {
                ProducerRecord<String, String> record = new ProducerRecord<>(
                        topic, event.getAggregateId(), event.getPayload());
                record.headers().add("X-Request-ID", requestId.getBytes(StandardCharsets.UTF_8));
                kafkaTemplate.send(record).get(kafkaTimeoutSeconds, TimeUnit.SECONDS);
            } else {
                kafkaTemplate.send(topic, event.getAggregateId(), event.getPayload())
                        .get(kafkaTimeoutSeconds, TimeUnit.SECONDS);
            }

            event.markAsProcessed();
            outboxRepository.save(event);
            publishedEvents.increment();

            log.info("Outbox event published: id={}, topic={}, key={}, type={}",
                    event.getId(), topic, event.getAggregateId(), event.getEventType());
        } catch (Exception exception) {
            event.registerFailedAttempt(maxAttempts, exception.toString());
            outboxRepository.save(event);
            failedAttempts.increment();

            log.error("Outbox publish failed: id={}, attempt={}/{}, status={}",
                    event.getId(), event.getAttempts(), maxAttempts, event.getStatus(), exception);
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
