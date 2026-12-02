package dev.ledgerpay.domain;

public final class IdempotencyConflictException extends DomainException {

    public IdempotencyConflictException(String key) {
        super("Idempotency-Key \"" + key + "\" was already used with a different request payload");
    }

    @Override
    public String code() {
        return "idempotency-conflict";
    }
}
