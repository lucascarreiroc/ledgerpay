package dev.ledgerpay.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.ledgerpay.domain.*;
import dev.ledgerpay.persistence.AccountRepository;
import dev.ledgerpay.persistence.LedgerEntryRepository;
import dev.ledgerpay.persistence.TransferRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Unit tests for the transfer orchestration logic. Collaborators are mocked so each rule (locking order,
 * idempotency, authorization, metrics) can be verified in isolation, in milliseconds, without a database.
 */
@ExtendWith(MockitoExtension.class)
class TransferServiceTest {

    @Mock AccountRepository accounts;
    @Mock TransferRepository transfers;
    @Mock LedgerEntryRepository entries;
    @Mock DomainEventRecorder events;
    @Mock PlatformTransactionManager txManager;
    @Captor ArgumentCaptor<List<LedgerEntry>> entriesCaptor;

    SimpleMeterRegistry meters;
    TransferService service;

    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    Account aliceAccount;
    Account bobAccount;

    @BeforeEach
    void setUp() {
        meters = new SimpleMeterRegistry();
        service = new TransferService(accounts, transfers, entries, events, txManager, meters);
        aliceAccount = Account.openCustomerAccount(alice, "BRL");
        aliceAccount.credit(brl(10_000));
        bobAccount = Account.openCustomerAccount(bob, "BRL");
    }

    @Test
    void movesMoneyAndWritesBalancedEntries() {
        givenLockable(aliceAccount, bobAccount);
        givenNoPreviousTransfer();

        TransferResult result = service.execute(transferCommand(brl(2_500), "key-1"));

        assertThat(result.replayed()).isFalse();
        assertThat(aliceAccount.balance()).isEqualTo(brl(7_500));
        assertThat(bobAccount.balance()).isEqualTo(brl(2_500));

        verify(entries).saveAll(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(LedgerEntry::getDirection, LedgerEntry::signedAmountMinor)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(EntryDirection.DEBIT, -2_500L),
                        org.assertj.core.groups.Tuple.tuple(EntryDirection.CREDIT, 2_500L));
        verify(events).record(eq("Transfer"), any(UUID.class), any(TransferCompletedEvent.class));
        assertThat(counter("TRANSFER", "success")).isEqualTo(1);
    }

    @Test
    void locksAccountsInAscendingIdOrderRegardlessOfDirection() {
        givenLockable(aliceAccount, bobAccount);
        givenNoPreviousTransfer();
        UUID lower = aliceAccount.getId().compareTo(bobAccount.getId()) < 0 ? aliceAccount.getId() : bobAccount.getId();
        UUID higher = lower.equals(aliceAccount.getId()) ? bobAccount.getId() : aliceAccount.getId();

        service.execute(transferCommand(brl(100), "key-order"));

        var order = inOrder(accounts);
        order.verify(accounts).findByIdForUpdate(lower);
        order.verify(accounts).findByIdForUpdate(higher);
    }

    @Test
    void insufficientFundsRollsBackWithoutRecordingEvents() {
        givenLockable(aliceAccount, bobAccount);
        givenNoPreviousTransfer();

        assertThatThrownBy(() -> service.execute(transferCommand(brl(10_001), "key-2")))
                .isInstanceOf(InsufficientFundsException.class);

        verify(entries, never()).saveAll(any());
        verify(events, never()).record(anyString(), any(), any());
        assertThat(counter("TRANSFER", "insufficient-funds")).isEqualTo(1);
    }

    @Test
    void onlyTheOwnerCanMoveMoneyOutOfAnAccount() {
        givenLockable(aliceAccount, bobAccount);
        givenNoPreviousTransfer();
        var command = new TransferCommand(bob, TransferKind.TRANSFER, aliceAccount.getId(), bobAccount.getId(),
                brl(100), null, "key-3");

        assertThatThrownBy(() -> service.execute(command)).isInstanceOf(AccessDeniedToAccountException.class);
    }

    @Test
    void customersCannotTransferToSystemAccounts() {
        Account system = Account.openSystemAccount("BRL");
        givenLockable(aliceAccount, system);
        givenNoPreviousTransfer();
        var command = new TransferCommand(alice, TransferKind.TRANSFER, aliceAccount.getId(), system.getId(),
                brl(100), null, "key-4");

        assertThatThrownBy(() -> service.execute(command)).isInstanceOf(InvalidTransferException.class);
    }

    @Test
    void depositsAreDebitedFromTheSystemSettlementAccount() {
        Account system = Account.openSystemAccount("BRL");
        when(accounts.findIdsByTypeAndCurrency(AccountType.SYSTEM, "BRL")).thenReturn(List.of(system.getId()));
        givenLockable(system, bobAccount);
        givenNoPreviousTransfer();

        service.execute(new TransferCommand(bob, TransferKind.DEPOSIT, null, bobAccount.getId(), brl(5_000),
                "Deposit", "dep-1"));

        assertThat(bobAccount.balance()).isEqualTo(brl(5_000));
        assertThat(system.balance()).isEqualTo(brl(-5_000));
    }

    @Nested
    class Idempotency {

        @Test
        void replaysPreviousResultWithoutTouchingAccounts() {
            var command = transferCommand(brl(100), "same-key");
            Transfer previous = existingTransferFor(command, command.fingerprint());
            when(transfers.findByInitiatedByAndIdempotencyKey(alice, "same-key")).thenReturn(Optional.of(previous));

            TransferResult result = service.execute(command);

            assertThat(result.replayed()).isTrue();
            assertThat(result.transfer()).isSameAs(previous);
            verify(accounts, never()).findByIdForUpdate(any());
            assertThat(counter("TRANSFER", "replayed")).isEqualTo(1);
        }

        @Test
        void rejectsSameKeyWithDifferentPayload() {
            var command = transferCommand(brl(100), "same-key");
            Transfer previous = existingTransferFor(command, "another-hash");
            when(transfers.findByInitiatedByAndIdempotencyKey(alice, "same-key")).thenReturn(Optional.of(previous));

            assertThatThrownBy(() -> service.execute(command)).isInstanceOf(IdempotencyConflictException.class);
        }

        @Test
        void resolvesConcurrentDuplicateToTheWinningTransfer() {
            var command = transferCommand(brl(100), "race-key");
            Transfer winner = existingTransferFor(command, command.fingerprint());
            givenLockable(aliceAccount, bobAccount);
            // empty before the transaction, empty after locking, then the winner is visible after the conflict
            when(transfers.findByInitiatedByAndIdempotencyKey(alice, "race-key"))
                    .thenReturn(Optional.empty(), Optional.empty(), Optional.of(winner));
            when(transfers.saveAndFlush(any(Transfer.class)))
                    .thenThrow(new DataIntegrityViolationException("uq_transfer_idempotency"));

            TransferResult result = service.execute(command);

            assertThat(result.replayed()).isTrue();
            assertThat(result.transfer()).isSameAs(winner);
        }
    }

    private TransferCommand transferCommand(Money amount, String key) {
        return new TransferCommand(alice, TransferKind.TRANSFER, aliceAccount.getId(), bobAccount.getId(), amount,
                null, key);
    }

    private Transfer existingTransferFor(TransferCommand c, String hash) {
        return new Transfer(c.kind(), c.requestedBy(), c.sourceAccountId(), c.destinationAccountId(), c.amount(),
                c.description(), c.idempotencyKey(), hash);
    }

    private void givenLockable(Account... toLock) {
        for (Account a : toLock) {
            when(accounts.findByIdForUpdate(a.getId())).thenReturn(Optional.of(a));
        }
    }

    private void givenNoPreviousTransfer() {
        when(transfers.findByInitiatedByAndIdempotencyKey(any(), anyString())).thenReturn(Optional.empty());
    }

    private double counter(String kind, String outcome) {
        var c = meters.find("ledgerpay.transfers").tags("kind", kind, "outcome", outcome).counter();
        return c == null ? 0 : c.count();
    }

    private static Money brl(long minor) {
        return new Money(minor, "BRL");
    }
}
