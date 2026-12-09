package dev.ledgerpay.application;

/**
 * Outcome of asking for one request's worth of budget.
 *
 * @param retryAfterSeconds when rejected, how long until a request would be accepted again (at least 1)
 */
public record RateLimitDecision(boolean allowed, long limit, long remaining, long retryAfterSeconds) {

    public static RateLimitDecision allowed(long limit, long remaining) {
        return new RateLimitDecision(true, limit, remaining, 0);
    }

    public static RateLimitDecision rejected(long limit, long retryAfterSeconds) {
        return new RateLimitDecision(false, limit, 0, Math.max(1, retryAfterSeconds));
    }
}
