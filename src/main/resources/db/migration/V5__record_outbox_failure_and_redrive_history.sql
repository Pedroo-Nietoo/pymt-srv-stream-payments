ALTER TABLE outbox_events
    ADD COLUMN last_error TEXT,
    ADD COLUMN redrive_count INT NOT NULL DEFAULT 0;
