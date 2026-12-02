package dev.ledgerpay.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * Something the user should know about. Stores structured data instead of a message so the client
 * can render it in its own language.
 */
@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private NotificationType type;

    @Column(name = "transfer_id", nullable = false)
    private UUID transferId;

    @Column(name = "account_id", nullable = false)
    private UUID accountId;

    @Column(name = "counterparty_account")
    private UUID counterpartyAccount;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    protected Notification() {
    }

    public Notification(UUID userId, UUID eventId, NotificationType type, UUID transferId, UUID accountId,
                        UUID counterpartyAccount, Money amount, Instant occurredAt) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.eventId = eventId;
        this.type = type;
        this.transferId = transferId;
        this.accountId = accountId;
        this.counterpartyAccount = counterpartyAccount;
        this.amountMinor = amount.amountMinor();
        this.currency = amount.currency();
        // Event time, not processing time: Kafka partitions may be consumed out of order.
        this.createdAt = occurredAt;
    }

    public void markRead() {
        if (readAt == null) {
            readAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getEventId() { return eventId; }
    public NotificationType getType() { return type; }
    public UUID getTransferId() { return transferId; }
    public UUID getAccountId() { return accountId; }
    public UUID getCounterpartyAccount() { return counterpartyAccount; }
    public Money amount() { return new Money(amountMinor, currency); }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getReadAt() { return readAt; }
}
