ALTER TABLE outbox
    ADD COLUMN event_type VARCHAR(50) NOT NULL DEFAULT 'OrderCreated';
