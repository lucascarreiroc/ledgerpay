package dev.ledgerpay.domain;

public final class AccessDeniedToAccountException extends DomainException {

    public AccessDeniedToAccountException(java.util.UUID accountId) {
        super("You are not the owner of account " + accountId);
    }

    @Override
    public String code() {
        return "account-access-denied";
    }
}
