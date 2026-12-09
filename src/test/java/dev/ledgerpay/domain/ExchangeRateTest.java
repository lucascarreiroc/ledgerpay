package dev.ledgerpay.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ExchangeRateTest {

    final ExchangeRate brlToUsd = new ExchangeRate("BRL", "USD", new BigDecimal("0.18"));

    @Test
    void convertsIntoTheQuoteCurrency() {
        assertThat(brlToUsd.convert(new Money(10_000, "BRL"))).isEqualTo(new Money(1_800, "USD"));
    }

    @ParameterizedTest(name = "{0} BRL x 0.18 = {1} USD")
    @CsvSource({
            "0.25, 0.04",   // 0.045  -> half-even rounds to the even cent
            "0.75, 0.14",   // 0.135  -> half-even rounds to the even cent
            "1.00, 0.18",
            "0.13, 0.02",   // 0.0234 -> down
            "0.20, 0.04",   // 0.036  -> up
    })
    void roundsHalfEvenToTheCent(String amount, String expected) {
        Money converted = brlToUsd.convert(Money.of(new BigDecimal(amount), "BRL"));

        assertThat(converted).isEqualTo(Money.of(new BigDecimal(expected), "USD"));
    }

    @Test
    void refusesAmountsThatWouldArriveAsZero() {
        // 0.02 BRL -> 0.0036 USD: the sender would pay and the receiver would get nothing.
        assertThatThrownBy(() -> brlToUsd.convert(new Money(2, "BRL")))
                .isInstanceOf(InvalidAmountException.class)
                .hasMessageContaining("too small");
    }

    @Test
    void onlyConvertsFromTheBaseCurrency() {
        assertThatThrownBy(() -> brlToUsd.convert(new Money(100, "EUR"))).isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void comparesRatesByValueNotByScale() {
        assertThat(brlToUsd.hasRate(new BigDecimal("0.18000000"))).isTrue();
        assertThat(brlToUsd.hasRate(new BigDecimal("0.181"))).isFalse();
        assertThat(brlToUsd.getRate()).isEqualByComparingTo("0.18").hasToString("0.18");
    }

    @Test
    void rejectsInvalidRates() {
        assertThatThrownBy(() -> new ExchangeRate("BRL", "USD", BigDecimal.ZERO)).isInstanceOf(InvalidAmountException.class);
        assertThatThrownBy(() -> new ExchangeRate("BRL", "USD", new BigDecimal("-1"))).isInstanceOf(InvalidAmountException.class);
        assertThatThrownBy(() -> new ExchangeRate("BRL", "USD", new BigDecimal("0.123456789")))
                .isInstanceOf(InvalidAmountException.class);
        assertThatThrownBy(() -> new ExchangeRate("BRL", "BRL", BigDecimal.ONE)).isInstanceOf(InvalidTransferException.class);
        assertThatThrownBy(() -> new ExchangeRate("BRL", "XXZ", BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void transferRecordsTheConvertedLegAndTheRate() {
        Transfer transfer = new Transfer(TransferKind.TRANSFER, java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                java.util.UUID.randomUUID(), new Money(5_000, "BRL"), null, "k", "h");
        assertThat(transfer.isCrossCurrency()).isFalse();
        assertThat(transfer.destinationAmount()).isEqualTo(new Money(5_000, "BRL"));
        assertThat(transfer.getExchangeRate()).isNull();

        transfer.convertWith(brlToUsd);

        assertThat(transfer.isCrossCurrency()).isTrue();
        assertThat(transfer.amount()).isEqualTo(new Money(5_000, "BRL"));
        assertThat(transfer.destinationAmount()).isEqualTo(new Money(900, "USD"));
        assertThat(transfer.getExchangeRate()).isEqualByComparingTo("0.18");
    }
}
