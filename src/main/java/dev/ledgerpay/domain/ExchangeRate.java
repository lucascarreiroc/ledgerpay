package dev.ledgerpay.domain;

import jakarta.persistence.*;
import java.io.Serializable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Currency;
import java.util.Objects;

/**
 * How many units of {@code quote} one unit of {@code base} buys. Each direction is its own row
 * (BRL->USD is not derived from USD->BRL), which is how real quotes work: the gap between the two
 * is the bank's spread.
 */
@Entity
@Table(name = "exchange_rates")
public class ExchangeRate {

    /** Banker's rounding: on average, rounding errors cancel out instead of always favouring one side. */
    public static final RoundingMode ROUNDING = RoundingMode.HALF_EVEN;
    public static final int MAX_SCALE = 8;

    @EmbeddedId
    private Pair pair;

    @Column(nullable = false, precision = 18, scale = MAX_SCALE)
    private BigDecimal rate;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ExchangeRate() {
    }

    public ExchangeRate(String base, String quote, BigDecimal rate) {
        Currency.getInstance(base);
        Currency.getInstance(quote);
        if (base.equals(quote)) {
            throw new InvalidTransferException("An exchange rate needs two different currencies");
        }
        this.pair = new Pair(base, quote);
        changeRate(rate);
    }

    public void changeRate(BigDecimal newRate) {
        Objects.requireNonNull(newRate, "rate");
        if (newRate.signum() <= 0) {
            throw new InvalidAmountException("Exchange rate must be greater than zero");
        }
        if (newRate.stripTrailingZeros().scale() > MAX_SCALE) {
            throw new InvalidAmountException("Exchange rate supports at most " + MAX_SCALE + " decimal places");
        }
        this.rate = newRate.setScale(MAX_SCALE, RoundingMode.UNNECESSARY);
        this.updatedAt = Instant.now();
    }

    /**
     * Converts an amount in {@code base} to {@code quote}, rounded to the quote currency's minor unit.
     * A result that rounds to zero is rejected: the sender would lose money and the receiver get nothing.
     */
    public Money convert(Money amount) {
        if (!amount.currency().equals(pair.base)) {
            throw new CurrencyMismatchException(pair.base, amount.currency());
        }
        int digits = Currency.getInstance(pair.quote).getDefaultFractionDigits();
        BigDecimal converted = amount.toDecimal().multiply(rate).setScale(digits, ROUNDING);
        if (converted.signum() <= 0) {
            throw new InvalidAmountException("Amount %s is too small to convert to %s".formatted(amount, pair.quote));
        }
        return Money.of(converted, pair.quote);
    }

    /** Compares by value, so 0.18 and 0.18000000 are the same rate. */
    public boolean hasRate(BigDecimal other) {
        return rate.compareTo(other) == 0;
    }

    public String getBase() { return pair.base; }
    public String getQuote() { return pair.quote; }
    public BigDecimal getRate() { return rate.stripTrailingZeros(); }
    public Instant getUpdatedAt() { return updatedAt; }

    @Embeddable
    public static class Pair implements Serializable {

        @Column(name = "base_currency", length = 3, nullable = false)
        private String base;

        @Column(name = "quote_currency", length = 3, nullable = false)
        private String quote;

        protected Pair() {
        }

        public Pair(String base, String quote) {
            this.base = base;
            this.quote = quote;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Pair p && base.equals(p.base) && quote.equals(p.quote);
        }

        @Override
        public int hashCode() {
            return Objects.hash(base, quote);
        }
    }
}
