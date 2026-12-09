package dev.ledgerpay.application;

import dev.ledgerpay.domain.Account;
import dev.ledgerpay.domain.Money;
import dev.ledgerpay.domain.Notification;
import dev.ledgerpay.domain.NotificationType;
import dev.ledgerpay.domain.TransferCompletedEvent;
import dev.ledgerpay.domain.TransferKind;
import dev.ledgerpay.persistence.AccountRepository;
import dev.ledgerpay.persistence.NotificationRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notifications;
    private final AccountRepository accounts;
    private final ApplicationEventPublisher events;

    public NotificationService(NotificationRepository notifications, AccountRepository accounts,
                               ApplicationEventPublisher events) {
        this.notifications = notifications;
        this.accounts = accounts;
        this.events = events;
    }

    /**
     * Idempotent event handler: the same event may be delivered more than once (at-least-once), but it
     * produces each notification only once thanks to the (event_id, user_id, type) check and unique
     * constraint. The type is part of the key because a transfer between two accounts of the same person
     * notifies that person twice: once as sender and once as receiver.
     *
     * @return number of notifications created
     */
    @Transactional
    public int onTransferCompleted(UUID eventId, TransferCompletedEvent event) {
        Money amount = new Money(event.amountMinor(), event.currency());
        List<Notification> toCreate = new ArrayList<>();

        if (event.kind() == TransferKind.DEPOSIT) {
            ownerOf(event.destinationAccountId()).ifPresent(owner -> toCreate.add(new Notification(owner, eventId,
                    NotificationType.DEPOSIT_CONFIRMED, event.transferId(), event.destinationAccountId(), null,
                    amount, event.occurredAt())));
        } else {
            ownerOf(event.sourceAccountId()).ifPresent(owner -> toCreate.add(new Notification(owner, eventId,
                    NotificationType.TRANSFER_SENT, event.transferId(), event.sourceAccountId(),
                    event.destinationAccountId(), amount, event.occurredAt())));
            // The receiver is told what arrived in their account, which differs after a conversion.
            ownerOf(event.destinationAccountId()).ifPresent(owner -> toCreate.add(new Notification(owner, eventId,
                    NotificationType.TRANSFER_RECEIVED, event.transferId(), event.destinationAccountId(),
                    event.sourceAccountId(), event.receivedAmount(), event.occurredAt())));
        }

        List<Notification> fresh = toCreate.stream()
                .filter(n -> !notifications.existsByEventIdAndUserIdAndType(eventId, n.getUserId(), n.getType()))
                .toList();
        if (fresh.size() < toCreate.size()) {
            log.info("Event {} already processed, skipping {} duplicate notification(s)", eventId,
                    toCreate.size() - fresh.size());
        }
        notifications.saveAll(fresh);
        if (!fresh.isEmpty()) {
            events.publishEvent(new NotificationsCreated(fresh));
        }
        return fresh.size();
    }

    @Transactional(readOnly = true)
    public List<Notification> latest(UUID userId, int limit) {
        return notifications.findByUserIdOrderByCreatedAtDesc(userId, Limit.of(Math.min(limit, 100)));
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID userId) {
        return notifications.countByUserIdAndReadAtIsNull(userId);
    }

    @Transactional
    public void markAllRead(UUID userId) {
        notifications.findByUserIdAndReadAtIsNull(userId).forEach(Notification::markRead);
    }

    private java.util.Optional<UUID> ownerOf(UUID accountId) {
        return accounts.findById(accountId).map(Account::getOwnerId);
    }
}
