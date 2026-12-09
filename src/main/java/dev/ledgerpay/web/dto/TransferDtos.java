package dev.ledgerpay.web.dto;

import dev.ledgerpay.domain.ExchangeRate;
import dev.ledgerpay.domain.Money;
import dev.ledgerpay.domain.Transfer;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class TransferDtos {

    private TransferDtos() {
    }

    public record TransferRequest(
            @NotNull UUID sourceAccountId,
            @NotNull UUID destinationAccountId,
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 13, fraction = 2) BigDecimal amount,
            @NotNull @Pattern(regexp = "BRL|USD|EUR") String currency,
            @Size(max = 140) String description,
            @Schema(description = "Only for accounts in different currencies: the rate shown to the user. "
                    + "If the current rate differs, the transfer is refused with 409 exchange-rate-changed.")
            @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 8)
            BigDecimal expectedExchangeRate) {
    }

    public record DepositRequest(
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 13, fraction = 2) BigDecimal amount,
            @NotNull @Pattern(regexp = "BRL|USD|EUR") String currency) {
    }

    /**
     * {@code amount}/{@code currency} left the source account; {@code destinationAmount}/{@code destinationCurrency}
     * reached the destination. They differ only when {@code exchangeRate} is not null.
     */
    public record TransferResponse(UUID id, String kind, UUID sourceAccountId, UUID destinationAccountId,
                                   BigDecimal amount, String currency, BigDecimal destinationAmount,
                                   String destinationCurrency, BigDecimal exchangeRate, String description,
                                   Instant createdAt) {
        public static TransferResponse from(Transfer t) {
            Money received = t.destinationAmount();
            return new TransferResponse(t.getId(), t.getKind().name(), t.getSourceAccountId(),
                    t.getDestinationAccountId(), t.amount().toDecimal(), t.amount().currency(), received.toDecimal(),
                    received.currency(), t.getExchangeRate(), t.getDescription(), t.getCreatedAt());
        }
    }

    public record ExchangeRateResponse(String base, String quote, BigDecimal rate, Instant updatedAt) {
        public static ExchangeRateResponse from(ExchangeRate r) {
            return new ExchangeRateResponse(r.getBase(), r.getQuote(), r.getRate(), r.getUpdatedAt());
        }
    }

    public record ExchangeRateUpdate(
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 8)
            BigDecimal rate) {
    }
}
