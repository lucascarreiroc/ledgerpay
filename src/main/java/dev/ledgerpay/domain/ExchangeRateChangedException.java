package dev.ledgerpay.domain;

import java.math.BigDecimal;

/** The client confirmed a conversion at one rate, but the rate is different now. Nothing was moved. */
public final class ExchangeRateChangedException extends DomainException {

    private final BigDecimal currentRate;

    public ExchangeRateChangedException(String base, String quote, BigDecimal expected, BigDecimal current) {
        super("Exchange rate %s->%s changed from %s to %s".formatted(base, quote, expected.toPlainString(),
                current.toPlainString()));
        this.currentRate = current;
    }

    public BigDecimal currentRate() {
        return currentRate;
    }

    @Override
    public String code() {
        return "exchange-rate-changed";
    }
}
