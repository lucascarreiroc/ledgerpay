package dev.ledgerpay.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * A transfer is an immutable record of money moving between two accounts. It always produces
 * exactly two ledger entries (one debit, one credit) of the same amount.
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

    public Money amount() {
        return new Money(amountMinor, currency);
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
