ALTER TABLE outbox_events
    ADD COLUMN IF NOT EXISTS request_id VARCHAR(64);
