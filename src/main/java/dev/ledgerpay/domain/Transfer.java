package dev.ledgerpay.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A transfer is an immutable record of money moving between two accounts. Within one currency it produces
 * two ledger entries (one debit, one credit) of the same amount. Across currencies it produces four: the
 * source amount goes into the bank's FX account of the source currency, and the converted amount comes
 * out of the FX account of the destination currency, so each currency still balances on its own.
 */
@Entity
@Table(name = "transfers")
public class Transfer {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransferKind kind;

    @Column(name = "initiated_by", nullable = false)
    private UUID initiatedBy;

    @Column(name = "source_account_id", nullable = false)
    private UUID sourceAccountId;

    @Column(name = "destination_account_id", nullable = false)
    private UUID destinationAccountId;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(nullable = false, length = 3)
    private String currency;

    /** Only set when the destination account is in another currency. */
    @Column(name = "destination_amount_minor")
    private Long destinationAmountMinor;

    @Column(name = "destination_currency", length = 3)
    private String destinationCurrency;

    @Column(name = "exchange_rate", precision = 18, scale = ExchangeRate.MAX_SCALE)
    private BigDecimal exchangeRate;

    @Column(length = 140)
    private String description;

    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false)
    private String requestHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Transfer() {
    }

    public Transfer(TransferKind kind, UUID initiatedBy, UUID sourceAccountId, UUID destinationAccountId,
                    Money amount, String description, String idempotencyKey, String requestHash) {
        if (sourceAccountId.equals(destinationAccountId)) {
            throw new InvalidTransferException("Source and destination accounts must be different");
        }
        this.id = UUID.randomUUID();
        this.kind = kind;
        this.initiatedBy = initiatedBy;
        this.sourceAccountId = sourceAccountId;
        this.destinationAccountId = destinationAccountId;
        this.amountMinor = amount.amountMinor();
        this.currency = amount.currency();
        this.description = description;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.createdAt = Instant.now();
    }

    /**
     * Converts the amount before it reaches the destination. Called once, when the transfer is created,
     * so the rate in force at that moment is the one recorded forever.
     */
    public Money convertWith(ExchangeRate rate) {
        Money converted = rate.convert(amount());
        this.destinationAmountMinor = converted.amountMinor();
        this.destinationCurrency = converted.currency();
        this.exchangeRate = rate.getRate();
        return converted;
    }

    /** Debited from the source account. */
    public Money amount() {
        return new Money(amountMinor, currency);
    }

    /** Credited to the destination account: the converted amount, or the same amount within one currency. */
    public Money destinationAmount() {
        return isCrossCurrency() ? new Money(destinationAmountMinor, destinationCurrency) : amount();
    }

    public boolean isCrossCurrency() {
        return destinationCurrency != null;
    }

    /** Null within one currency. */
    public BigDecimal getExchangeRate() {
        return exchangeRate == null ? null : exchangeRate.stripTrailingZeros();
    }

    public UUID getId() { return id; }
    public TransferKind getKind() { return kind; }
    public UUID getInitiatedBy() { return initiatedBy; }
    public UUID getSourceAccountId() { return sourceAccountId; }
    public UUID getDestinationAccountId() { return destinationAccountId; }
    public String getDescription() { return description; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public Instant getCreatedAt() { return createdAt; }
}
