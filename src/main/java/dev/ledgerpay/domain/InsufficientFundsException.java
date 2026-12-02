package dev.ledgerpay.domain;

public final class InsufficientFundsException extends DomainException {

    public InsufficientFundsException(java.util.UUID accountId) {
        super("Account " + accountId + " has insufficient funds");
    }

    @Override
    public String code() {
        return "insufficient-funds";
    }
}
