ALTER TABLE processed_order
    ADD COLUMN state VARCHAR(20) NOT NULL DEFAULT 'RESERVED';

CREATE TABLE outbox (
    id BIGSERIAL PRIMARY KEY,
    order_id BIGINT NOT NULL,
    event_type VARCHAR(50) NOT NULL,
    event_payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMPTZ NULL,
    attempts INT NOT NULL DEFAULT 0,
    last_error TEXT NULL,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    failed_at TIMESTAMPTZ NULL
);

CREATE INDEX idx_outbox_pending_due
    ON outbox (next_attempt_at, id)
    WHERE processed_at IS NULL AND failed_at IS NULL;
