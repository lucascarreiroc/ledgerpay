package dev.ledgerpay.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * Append-only ledger line. Entries are never updated or deleted: corrections are made with new transfers.
 */
@Entity
@Table(name = "ledger_entries")
public class LedgerEntry {

    @Id
    private UUID id;

    @Column(name = "transfer_id", nullable = false, updatable = false)
    private UUID transferId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private EntryDirection direction;

    @Column(name = "amount_minor", nullable = false, updatable = false)
    private long amountMinor;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "balance_after_minor", nullable = false, updatable = false)
    private long balanceAfterMinor;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LedgerEntry() {
    }

    private LedgerEntry(UUID transferId, UUID accountId, EntryDirection direction, Money amount, Money balanceAfter) {
        this.id = UUID.randomUUID();
        this.transferId = transferId;
        this.accountId = accountId;
        this.direction = direction;
        this.amountMinor = amount.amountMinor();
        this.currency = amount.currency();
        this.balanceAfterMinor = balanceAfter.amountMinor();
        this.createdAt = Instant.now();
    }

    public static LedgerEntry debit(Transfer transfer, Account account, Money balanceAfter) {
        return debit(transfer, account, transfer.amount(), balanceAfter);
    }

    public static LedgerEntry credit(Transfer transfer, Account account, Money balanceAfter) {
        return credit(transfer, account, transfer.amount(), balanceAfter);
    }

    /** For conversions, where each leg of the transfer has its own amount and currency. */
    public static LedgerEntry debit(Transfer transfer, Account account, Money amount, Money balanceAfter) {
        return new LedgerEntry(transfer.getId(), account.getId(), EntryDirection.DEBIT, amount, balanceAfter);
    }

    public static LedgerEntry credit(Transfer transfer, Account account, Money amount, Money balanceAfter) {
        return new LedgerEntry(transfer.getId(), account.getId(), EntryDirection.CREDIT, amount, balanceAfter);
    }

    /** Signed amount: credits increase the balance, debits decrease it. */
    public long signedAmountMinor() {
        return direction == EntryDirection.CREDIT ? amountMinor : -amountMinor;
    }

    public UUID getId() { return id; }
    public UUID getTransferId() { return transferId; }
    public UUID getAccountId() { return accountId; }
    public EntryDirection getDirection() { return direction; }
    public Money amount() { return new Money(amountMinor, currency); }
    public Money balanceAfter() { return new Money(balanceAfterMinor, currency); }
    public Instant getCreatedAt() { return createdAt; }
}
