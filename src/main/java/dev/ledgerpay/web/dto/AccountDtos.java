package dev.ledgerpay.web.dto;

import dev.ledgerpay.domain.Account;
import dev.ledgerpay.domain.LedgerEntry;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class AccountDtos {

    private AccountDtos() {
    }

    public record OpenAccountRequest(
            @Pattern(regexp = "BRL|USD|EUR", message = "supported currencies: BRL, USD, EUR") String currency) {
    }

    public record AccountResponse(UUID id, String currency, BigDecimal balance, Instant createdAt) {
        public static AccountResponse from(Account a) {
            return new AccountResponse(a.getId(), a.getCurrency(), a.balance().toDecimal(), a.getCreatedAt());
        }
    }

    public record EntryResponse(UUID id, UUID transferId, String direction, BigDecimal amount, BigDecimal balanceAfter,
                                String currency, Instant createdAt) {
        public static EntryResponse from(LedgerEntry e) {
            return new EntryResponse(e.getId(), e.getTransferId(), e.getDirection().name(), e.amount().toDecimal(),
                    e.balanceAfter().toDecimal(), e.amount().currency(), e.getCreatedAt());
        }
    }
}
