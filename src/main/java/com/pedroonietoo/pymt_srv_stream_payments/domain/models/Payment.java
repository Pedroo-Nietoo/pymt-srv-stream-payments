package com.pedroonietoo.pymt_srv_stream_payments.domain.models;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public class Payment {

    private final UUID id;
    private final String customerId;
    private final String idempotencyKey;
    private final Money money;
    private final PaymentMethod method;
    private PaymentStatus status;
    private String failureReason;
    private final Instant createdAt;
    private Instant updatedAt;
    private final Long version;

    private Payment(Builder builder) {
        this.id = Objects.requireNonNull(builder.id, "ID cannot be null");
        this.customerId = Objects.requireNonNull(builder.customerId, "CustomerId cannot be null");
        this.idempotencyKey = Objects.requireNonNull(builder.idempotencyKey, "IdempotencyKey cannot be null");
        this.money = Objects.requireNonNull(builder.money, "Money cannot be null");
        this.method = Objects.requireNonNull(builder.method, "PaymentMethod cannot be null");
        this.status = Objects.requireNonNull(builder.status, "PaymentStatus cannot be null");
        this.failureReason = builder.failureReason;
        this.createdAt = Objects.requireNonNull(builder.createdAt, "CreatedAt cannot be null");
        this.updatedAt = Objects.requireNonNull(builder.updatedAt, "UpdatedAt cannot be null");
        this.version = builder.version;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static Payment create(String customerId, String idempotencyKey, Money money, PaymentMethod method) {
        Instant now = Instant.now();
        return builder()
                .id(UUID.randomUUID())
                .customerId(customerId)
                .idempotencyKey(idempotencyKey)
                .money(money)
                .method(method)
                .status(PaymentStatus.PENDING)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    public void markAsProcessing() {
        validateTransition(PaymentStatus.PROCESSING);
        this.status = PaymentStatus.PROCESSING;
        this.updatedAt = Instant.now();
    }

    public void approve() {
        validateTransition(PaymentStatus.APPROVED);
        this.status = PaymentStatus.APPROVED;
        this.updatedAt = Instant.now();
    }

    public void cancel() {
        validateTransition(PaymentStatus.CANCELLED);
        this.status = PaymentStatus.CANCELLED;
        this.updatedAt = Instant.now();
    }

    public void requestCancellation() {
        validateTransition(PaymentStatus.CANCELLATION_REQUESTED);
        this.status = PaymentStatus.CANCELLATION_REQUESTED;
        this.updatedAt = Instant.now();
    }

    public void fail(String reason) {
        validateTransition(PaymentStatus.FAILED);
        this.status = PaymentStatus.FAILED;
        this.failureReason = reason;
        this.updatedAt = Instant.now();
    }

    private void validateTransition(PaymentStatus targetStatus) {
        if (!this.status.canTransitionTo(targetStatus)) {
            throw new IllegalStateException(
                    String.format("Cannot transition payment from %s to %s", this.status, targetStatus)
            );
        }
    }

    public UUID getId() { return id; }
    public String getCustomerId() { return customerId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public Money getMoney() { return money; }
    public PaymentMethod getMethod() { return method; }
    public PaymentStatus getStatus() { return status; }
    public String getFailureReason() { return failureReason; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }

    public boolean hasSameRequest(String customerId, Money requestedMoney, PaymentMethod requestedMethod) {
        return this.customerId.equals(customerId)
                && this.money.equals(requestedMoney)
                && this.method == requestedMethod;
    }

    public static final class Builder {
        private UUID id;
        private String customerId;
        private String idempotencyKey;
        private Money money;
        private PaymentMethod method;
        private PaymentStatus status;
        private String failureReason;
        private Instant createdAt;
        private Instant updatedAt;
        private Long version;

        private Builder() { }

        public Builder id(UUID id) { this.id = id; return this; }
        public Builder customerId(String customerId) { this.customerId = customerId; return this; }
        public Builder idempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; return this; }
        public Builder money(Money money) { this.money = money; return this; }
        public Builder method(PaymentMethod method) { this.method = method; return this; }
        public Builder status(PaymentStatus status) { this.status = status; return this; }
        public Builder failureReason(String failureReason) { this.failureReason = failureReason; return this; }
        public Builder createdAt(Instant createdAt) { this.createdAt = createdAt; return this; }
        public Builder updatedAt(Instant updatedAt) { this.updatedAt = updatedAt; return this; }
        public Builder version(Long version) { this.version = version; return this; }

        public Payment build() {
            return new Payment(this);
        }
    }
}
