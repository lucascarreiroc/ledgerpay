package dev.ledgerpay.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * An account holds a cached balance that is always consistent with the sum of its ledger entries.
 * Balance changes happen only through {@link #debit(Money)} and {@link #credit(Money)}, which enforce
 * the business invariants.
 */
@Entity
@Table(name = "accounts")
public class Account {

    @Id
    private UUID id;

    @Column(name = "owner_id")
    private UUID ownerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AccountType type;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Account() {
    }

    private Account(UUID ownerId, AccountType type, String currency) {
        this.id = UUID.randomUUID();
        this.ownerId = ownerId;
        this.type = type;
        this.currency = Money.zero(currency).currency();
        this.createdAt = Instant.now();
    }

    public static Account openCustomerAccount(UUID ownerId, String currency) {
        return new Account(ownerId, AccountType.CUSTOMER, currency);
    }

    public static Account openSystemAccount(String currency) {
        return new Account(null, AccountType.SYSTEM, currency);
    }

    public Money balance() {
        return new Money(balanceMinor, currency);
    }

    public Money debit(Money amount) {
        requirePositive(amount);
        Money newBalance = balance().minus(amount);
        if (type == AccountType.CUSTOMER && newBalance.amountMinor() < 0) {
            throw new InsufficientFundsException(id);
        }
        this.balanceMinor = newBalance.amountMinor();
        return newBalance;
    }

    public Money credit(Money amount) {
        requirePositive(amount);
        Money newBalance = balance().plus(amount);
        this.balanceMinor = newBalance.amountMinor();
        return newBalance;
    }

    public boolean isOwnedBy(UUID userId) {
        return ownerId != null && ownerId.equals(userId);
    }

    private static void requirePositive(Money amount) {
        if (!amount.isPositive()) {
            throw new InvalidAmountException("Amount must be greater than zero");
        }
    }

    public UUID getId() { return id; }
    public UUID getOwnerId() { return ownerId; }
    public AccountType getType() { return type; }
    public String getCurrency() { return currency; }
    public long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
}
