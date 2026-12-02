package dev.ledgerpay.domain;

import java.time.Instant;
import java.util.UUID;

/** Domain event emitted when money has been moved and both ledger entries were written. */
public record TransferCompletedEvent(
        UUID transferId,
        TransferKind kind,
        UUID sourceAccountId,
        UUID destinationAccountId,
        long amountMinor,
        String currency,
        Instant occurredAt) {

    public static TransferCompletedEvent from(Transfer t) {
        return new TransferCompletedEvent(t.getId(), t.getKind(), t.getSourceAccountId(),
                t.getDestinationAccountId(), t.amount().amountMinor(), t.amount().currency(), t.getCreatedAt());
    }
}
