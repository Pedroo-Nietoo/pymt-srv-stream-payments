ALTER TABLE payments
    DROP CONSTRAINT uk_payments_idempotency_key;

ALTER TABLE payments
    ADD CONSTRAINT uk_payments_customer_idempotency_key
        UNIQUE (customer_id, idempotency_key);

ALTER TABLE outbox_events
    ADD COLUMN claim_expires_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX idx_outbox_events_claim
    ON outbox_events (status, next_attempt_at, claim_expires_at);

CREATE TABLE processed_events (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(100) NOT NULL,
    aggregate_id VARCHAR(64) NOT NULL,
    processed_at TIMESTAMP WITH TIME ZONE NOT NULL
);
