package dev.ledgerpay.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.ledgerpay.domain.Account;
import dev.ledgerpay.domain.Notification;
import dev.ledgerpay.domain.NotificationType;
import dev.ledgerpay.domain.TransferCompletedEvent;
import dev.ledgerpay.domain.TransferKind;
import dev.ledgerpay.persistence.AccountRepository;
import dev.ledgerpay.persistence.NotificationRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock NotificationRepository notifications;
    @Mock AccountRepository accounts;
    @Mock ApplicationEventPublisher events;
    @InjectMocks NotificationService service;

    final UUID eventId = UUID.randomUUID();
    final Account aliceAccount = Account.openCustomerAccount(UUID.randomUUID(), "BRL");
    final Account bobAccount = Account.openCustomerAccount(UUID.randomUUID(), "BRL");

    @Test
    @SuppressWarnings("unchecked")
    void transferNotifiesSenderAndReceiver() {
        givenAccounts(aliceAccount, bobAccount);

        int created = service.onTransferCompleted(eventId, event(TransferKind.TRANSFER, aliceAccount, bobAccount));

        assertThat(created).isEqualTo(2);
        ArgumentCaptor<List<Notification>> saved = ArgumentCaptor.forClass(List.class);
        verify(notifications).saveAll(saved.capture());
        assertThat(saved.getValue())
                .extracting(Notification::getUserId, Notification::getType)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(aliceAccount.getOwnerId(), NotificationType.TRANSFER_SENT),
                        org.assertj.core.groups.Tuple.tuple(bobAccount.getOwnerId(), NotificationType.TRANSFER_RECEIVED));
    }

    @Test
    @SuppressWarnings("unchecked")
    void notificationsCarryTheEventTimeSoTheFeedStaysOrderedEvenIfConsumedOutOfOrder() {
        givenAccounts(aliceAccount, bobAccount);
        Instant occurredAt = Instant.parse("2026-01-01T10:00:00Z");
        var event = new TransferCompletedEvent(UUID.randomUUID(), TransferKind.TRANSFER, aliceAccount.getId(),
                bobAccount.getId(), 1_000, "BRL", occurredAt);

        service.onTransferCompleted(eventId, event);

        ArgumentCaptor<List<Notification>> saved = ArgumentCaptor.forClass(List.class);
        verify(notifications).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(Notification::getCreatedAt).containsOnly(occurredAt);
    }

    @Test
    void depositNotifiesOnlyTheAccountOwner() {
        Account system = Account.openSystemAccount("BRL");
        when(accounts.findById(bobAccount.getId())).thenReturn(Optional.of(bobAccount));

        int created = service.onTransferCompleted(eventId, event(TransferKind.DEPOSIT, system, bobAccount));

        assertThat(created).isEqualTo(1);
    }

    @Test
    void redeliveredEventDoesNotDuplicateNotifications() {
        givenAccounts(aliceAccount, bobAccount);
        when(notifications.existsByEventIdAndUserIdAndType(eq(eventId), any(), any())).thenReturn(true);

        int created = service.onTransferCompleted(eventId, event(TransferKind.TRANSFER, aliceAccount, bobAccount));

        assertThat(created).isZero();
        verify(notifications).saveAll(List.of());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void publishesTheNewNotificationsSoTheyCanBePushedToConnectedClients() {
        givenAccounts(aliceAccount, bobAccount);

        service.onTransferCompleted(eventId, event(TransferKind.TRANSFER, aliceAccount, bobAccount));

        ArgumentCaptor<NotificationsCreated> published = ArgumentCaptor.forClass(NotificationsCreated.class);
        verify(events).publishEvent(published.capture());
        assertThat(published.getValue().notifications()).hasSize(2);
    }

    private void givenAccounts(Account... all) {
        for (Account a : all) {
            when(accounts.findById(a.getId())).thenReturn(Optional.of(a));
        }
    }

    private static TransferCompletedEvent event(TransferKind kind, Account from, Account to) {
        return new TransferCompletedEvent(UUID.randomUUID(), kind, from.getId(), to.getId(), 1_000, "BRL",
                Instant.now());
    }
}
