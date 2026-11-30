ALTER TABLE outbox
    ADD COLUMN attempts INT NOT NULL DEFAULT 0,
    ADD COLUMN last_error TEXT NULL,
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN failed_at TIMESTAMPTZ NULL;

DROP INDEX IF EXISTS idx_outbox_unprocessed;

CREATE INDEX idx_outbox_pending_due
    ON outbox (next_attempt_at, id)
    WHERE processed_at IS NULL AND failed_at IS NULL;
