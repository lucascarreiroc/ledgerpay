package dev.ledgerpay.domain;

public final class CurrencyMismatchException extends DomainException {

    public CurrencyMismatchException(String expected, String actual) {
        super("Currency mismatch: expected " + expected + " but got " + actual);
    }

    @Override
    public String code() {
        return "currency-mismatch";
    }
}
