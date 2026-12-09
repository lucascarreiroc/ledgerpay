package dev.ledgerpay.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain event emitted when money has been moved and all ledger entries were written.
 *
 * <p>The destination fields were added with currency conversion. They are boxed so events written
 * before that (still in the outbox or on the topic) deserialize with nulls, meaning "same currency".
 */
public record TransferCompletedEvent(
        UUID transferId,
        TransferKind kind,
        UUID sourceAccountId,
        UUID destinationAccountId,
        long amountMinor,
        String currency,
        Instant occurredAt,
        Long destinationAmountMinor,
        String destinationCurrency,
        BigDecimal exchangeRate) {

    /** Same-currency event, the shape used before currency conversion existed. */
    public TransferCompletedEvent(UUID transferId, TransferKind kind, UUID sourceAccountId,
                                  UUID destinationAccountId, long amountMinor, String currency, Instant occurredAt) {
        this(transferId, kind, sourceAccountId, destinationAccountId, amountMinor, currency, occurredAt,
                null, null, null);
    }

    public static TransferCompletedEvent from(Transfer t) {
        Money received = t.destinationAmount();
        return new TransferCompletedEvent(t.getId(), t.getKind(), t.getSourceAccountId(),
                t.getDestinationAccountId(), t.amount().amountMinor(), t.amount().currency(), t.getCreatedAt(),
                received.amountMinor(), received.currency(), t.getExchangeRate());
    }

    /** What the destination account received. */
    public Money receivedAmount() {
        return destinationAmountMinor == null
                ? new Money(amountMinor, currency)
                : new Money(destinationAmountMinor, destinationCurrency);
    }
}
