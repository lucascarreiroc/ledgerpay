package dev.ledgerpay.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MoneyTest {

    @ParameterizedTest
    @CsvSource({"10.50,BRL,1050", "0.01,USD,1", "100,EUR,10000", "1234567.89,BRL,123456789"})
    void convertsDecimalToMinorUnits(String amount, String currency, long expectedMinor) {
        assertThat(Money.of(new BigDecimal(amount), currency).amountMinor()).isEqualTo(expectedMinor);
    }

    @Test
    void rejectsMorePrecisionThanTheCurrencyAllows() {
        assertThatThrownBy(() -> Money.of(new BigDecimal("1.001"), "BRL"))
                .isInstanceOf(InvalidAmountException.class);
    }

    @Test
    void acceptsTrailingZerosBeyondPrecision() {
        assertThat(Money.of(new BigDecimal("1.500"), "BRL").amountMinor()).isEqualTo(150);
    }

    @Test
    void rejectsArithmeticBetweenDifferentCurrencies() {
        assertThatThrownBy(() -> new Money(100, "BRL").plus(new Money(100, "USD")))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void detectsOverflowInsteadOfSilentlyWrapping() {
        assertThatThrownBy(() -> new Money(Long.MAX_VALUE, "BRL").plus(new Money(1, "BRL")))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void rejectsInvalidCurrencyCode() {
        assertThatThrownBy(() -> new Money(1, "XYZ1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void formatsWithCurrencyPrecision() {
        assertThat(new Money(1050, "BRL").toDecimal()).isEqualByComparingTo("10.50");
        assertThat(new Money(1050, "BRL")).hasToString("10.50 BRL");
    }
}
