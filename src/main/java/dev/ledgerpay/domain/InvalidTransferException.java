package dev.ledgerpay.domain;

public final class InvalidTransferException extends DomainException {

    public InvalidTransferException(String message) {
        super(message);
    }

    @Override
    public String code() {
        return "invalid-transfer";
    }
}
