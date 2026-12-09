-- RS256 signing keys, rotated and shared by every instance. Private keys are encrypted by the application.
CREATE TABLE signing_keys (
    kid                   VARCHAR(64) PRIMARY KEY,
    public_key            TEXT        NOT NULL,
    private_key_encrypted TEXT        NOT NULL,
    created_at            TIMESTAMP WITH TIME ZONE NOT NULL
);

-- Refresh tokens are stored as SHA-256 hashes: a database dump does not hand out sessions.
-- Each login starts a family; every refresh marks the token used and adds a new one to the family.
CREATE TABLE refresh_tokens (
    id         UUID        PRIMARY KEY,
    user_id    UUID        NOT NULL REFERENCES users (id),
    family_id  UUID        NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at    TIMESTAMP WITH TIME ZONE,
    revoked_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uq_refresh_token_hash UNIQUE (token_hash)
);
CREATE INDEX idx_refresh_tokens_family ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_expires ON refresh_tokens (expires_at);
