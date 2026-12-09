package dev.ledgerpay.domain;

public final class ExchangeRateUnavailableException extends DomainException {

    public ExchangeRateUnavailableException(String base, String quote) {
        super("No exchange rate from " + base + " to " + quote);
    }

    @Override
    public String code() {
        return "exchange-rate-unavailable";
    }
}
