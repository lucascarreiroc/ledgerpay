package dev.ledgerpay.domain;

public final class InvalidAmountException extends DomainException {

    public InvalidAmountException(String message) {
        super(message);
    }

    @Override
    public String code() {
        return "invalid-amount";
    }
}
