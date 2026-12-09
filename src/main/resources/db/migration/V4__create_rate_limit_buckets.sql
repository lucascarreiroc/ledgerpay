-- Token-bucket state for rate limiting, shared by every application instance.
-- Managed by Bucket4j: "state" is its serialized bucket, "expires_at" (epoch millis) lets
-- idle buckets be purged once they would have refilled completely anyway.
CREATE TABLE rate_limit_buckets (
    id         VARCHAR(400) PRIMARY KEY,
    state      BYTEA,
    expires_at BIGINT
);

CREATE INDEX idx_rate_limit_buckets_expires_at ON rate_limit_buckets (expires_at);
