package dev.ledgerpay.web.dto;

import dev.ledgerpay.domain.Transfer;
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
            @Size(max = 140) String description) {
    }

    public record DepositRequest(
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 13, fraction = 2) BigDecimal amount,
            @NotNull @Pattern(regexp = "BRL|USD|EUR") String currency) {
    }

    public record TransferResponse(UUID id, String kind, UUID sourceAccountId, UUID destinationAccountId,
                                   BigDecimal amount, String currency, String description, Instant createdAt) {
        public static TransferResponse from(Transfer t) {
            return new TransferResponse(t.getId(), t.getKind().name(), t.getSourceAccountId(),
                    t.getDestinationAccountId(), t.amount().toDecimal(), t.amount().currency(), t.getDescription(),
                    t.getCreatedAt());
        }
    }
}
