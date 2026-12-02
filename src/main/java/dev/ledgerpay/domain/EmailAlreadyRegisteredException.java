package dev.ledgerpay.domain;

public final class EmailAlreadyRegisteredException extends DomainException {

    public EmailAlreadyRegisteredException(String email) {
        super("Email " + email + " is already registered");
    }

    @Override
    public String code() {
        return "email-already-registered";
    }
}
