package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_events")
public class OutboxEventJpaEntity {

    @Id
    private UUID id;

    @Column(name = "aggregate_type", nullable = false, length = 64)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, length = 64)
    private String aggregateId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OutboxStatus status;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "claim_expires_at")
    private Instant claimExpiresAt;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(name = "redrive_count", nullable = false)
    private int redriveCount;

    @Column(name = "request_id", length = 64)
    private String requestId;

    protected OutboxEventJpaEntity() {
    }

    public OutboxEventJpaEntity(
            UUID id,
            String aggregateType,
            String aggregateId,
            String eventType,
            String payload
    ) {
        this.id = id;
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.eventType = eventType;
        this.payload = payload;
        this.status = OutboxStatus.PENDING;
        this.attempts = 0;
        this.createdAt = Instant.now();
        this.nextAttemptAt = Instant.now();
    }

    public void markAsProcessed() {
        this.status = OutboxStatus.PROCESSED;
        this.processedAt = Instant.now();
        this.claimExpiresAt = null;
    }

    public void claimUntil(Instant expiresAt) {
        this.status = OutboxStatus.PROCESSING;
        this.claimExpiresAt = expiresAt;
    }

    public void registerFailedAttempt(int maxAttempts) {
        registerFailedAttempt(maxAttempts, null);
    }

    public void registerFailedAttempt(int maxAttempts, String error) {
        this.attempts++;
        this.claimExpiresAt = null;
        this.lastError = error;
        if (this.attempts >= maxAttempts) {
            this.status = OutboxStatus.FAILED;
        } else {
            this.status = OutboxStatus.PENDING;
            long backoffSeconds = (long) Math.pow(2, this.attempts);
            this.nextAttemptAt = Instant.now().plusSeconds(backoffSeconds);
        }
    }

    public void redrive() {
        if (this.status != OutboxStatus.FAILED) {
            throw new IllegalStateException("Only failed outbox events can be redriven");
        }
        this.status = OutboxStatus.PENDING;
        this.attempts = 0;
        this.nextAttemptAt = Instant.now();
        this.claimExpiresAt = null;
        this.redriveCount++;
    }

    public UUID getId() { return id; }
    public String getAggregateType() { return aggregateType; }
    public String getAggregateId() { return aggregateId; }
    public String getEventType() { return eventType; }
    public String getPayload() { return payload; }
    public OutboxStatus getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getProcessedAt() { return processedAt; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public Instant getClaimExpiresAt() { return claimExpiresAt; }
    public String getLastError() { return lastError; }
    public int getRedriveCount() { return redriveCount; }
    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }
}