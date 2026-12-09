package dev.ledgerpay.application;

/** Thrown when a request is over its budget; mapped to HTTP 429 with a Retry-After header. */
public class RateLimitExceededException extends RuntimeException {

    private final transient RateLimitDecision decision;

    public RateLimitExceededException(RateLimitPolicy policy, RateLimitDecision decision) {
        super("Too many requests (" + policy.name().toLowerCase() + "), retry in "
                + decision.retryAfterSeconds() + "s");
        this.decision = decision;
    }

    public RateLimitDecision decision() {
        return decision;
    }
}
