CREATE TABLE users (
    id            UUID PRIMARY KEY,
    email         VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role          VARCHAR(16)  NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE accounts (
    id            UUID PRIMARY KEY,
    owner_id      UUID REFERENCES users (id),
    type          VARCHAR(16) NOT NULL,
    currency      VARCHAR(3)  NOT NULL,
    balance_minor BIGINT      NOT NULL DEFAULT 0,
    version       BIGINT      NOT NULL DEFAULT 0,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    -- Defense in depth: the domain already prevents this, the database guarantees it.
    CONSTRAINT chk_customer_non_negative CHECK (type = 'SYSTEM' OR balance_minor >= 0)
);
CREATE INDEX idx_accounts_owner ON accounts (owner_id);

CREATE TABLE transfers (
    id                     UUID PRIMARY KEY,
    kind                   VARCHAR(16)  NOT NULL,
    initiated_by           UUID         NOT NULL REFERENCES users (id),
    source_account_id      UUID         NOT NULL REFERENCES accounts (id),
    destination_account_id UUID         NOT NULL REFERENCES accounts (id),
    amount_minor           BIGINT       NOT NULL,
    currency               VARCHAR(3)   NOT NULL,
    description            VARCHAR(140),
    idempotency_key        VARCHAR(128) NOT NULL,
    request_hash           VARCHAR(64)  NOT NULL,
    created_at             TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_transfer_idempotency UNIQUE (initiated_by, idempotency_key),
    CONSTRAINT chk_transfer_positive CHECK (amount_minor > 0),
    CONSTRAINT chk_transfer_distinct CHECK (source_account_id <> destination_account_id)
);

CREATE TABLE ledger_entries (
    id                  UUID PRIMARY KEY,
    transfer_id         UUID        NOT NULL REFERENCES transfers (id),
    account_id          UUID        NOT NULL REFERENCES accounts (id),
    direction           VARCHAR(6)  NOT NULL,
    amount_minor        BIGINT      NOT NULL,
    currency            VARCHAR(3)  NOT NULL,
    balance_after_minor BIGINT      NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_entry_positive CHECK (amount_minor > 0)
);
CREATE INDEX idx_entries_account_created ON ledger_entries (account_id, created_at);
CREATE INDEX idx_entries_transfer ON ledger_entries (transfer_id);

CREATE TABLE outbox_events (
    id             UUID PRIMARY KEY,
    aggregate_type VARCHAR(64)  NOT NULL,
    aggregate_id   UUID         NOT NULL,
    event_type     VARCHAR(128) NOT NULL,
    payload        TEXT         NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at   TIMESTAMP WITH TIME ZONE,
    attempts       INT          NOT NULL DEFAULT 0,
    last_error     VARCHAR(512)
);
CREATE INDEX idx_outbox_unpublished ON outbox_events (published_at, created_at);
