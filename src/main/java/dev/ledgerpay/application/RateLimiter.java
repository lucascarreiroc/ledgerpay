package dev.ledgerpay.application;

/** Port for request budgets; the token-bucket implementation lives in the infrastructure layer. */
public interface RateLimiter {

    /** Takes one request from the budget of {@code policy} for {@code key}. Never blocks. */
    RateLimitDecision tryAcquire(RateLimitPolicy policy, String key);
}
