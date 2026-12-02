package dev.ledgerpay.domain;

public final class AccountNotFoundException extends DomainException {

    public AccountNotFoundException(java.util.UUID accountId) {
        super("Account " + accountId + " not found");
    }

    @Override
    public String code() {
        return "account-not-found";
    }
}
