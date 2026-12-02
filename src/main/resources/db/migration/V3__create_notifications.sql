CREATE TABLE notifications (
    id                   UUID PRIMARY KEY,
    user_id              UUID        NOT NULL REFERENCES users (id),
    event_id             UUID        NOT NULL,
    type                 VARCHAR(32) NOT NULL,
    transfer_id          UUID        NOT NULL,
    account_id           UUID        NOT NULL,
    counterparty_account UUID,
    amount_minor         BIGINT      NOT NULL,
    currency             VARCHAR(3)  NOT NULL,
    created_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    read_at              TIMESTAMP WITH TIME ZONE,
    -- Idempotent consumer: Kafka delivers at-least-once, the database guarantees exactly-once effect.
    CONSTRAINT uq_notification_event_user UNIQUE (event_id, user_id)
);
CREATE INDEX idx_notifications_user_created ON notifications (user_id, created_at);
