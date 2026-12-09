package dev.ledgerpay.application;

import dev.ledgerpay.domain.*;
import dev.ledgerpay.persistence.AccountRepository;
import dev.ledgerpay.persistence.LedgerEntryRepository;
import dev.ledgerpay.persistence.TransferRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves money between accounts using double-entry bookkeeping.
 *
 * <p>Guarantees:
 * <ul>
 *   <li><b>Atomicity</b>: transfer, both ledger entries, balance updates and the outbox event are committed together.</li>
 *   <li><b>Isolation</b>: both accounts are locked with {@code SELECT ... FOR UPDATE} in ascending id order,
 *       which serializes concurrent transfers on the same accounts and makes deadlocks impossible.</li>
 *   <li><b>Idempotency</b>: a retried request with the same Idempotency-Key returns the original result;
 *       a concurrent duplicate is caught by a unique constraint and resolved to the winner's result.</li>
 * </ul>
 */
@Service
public class TransferService {

    private static final Logger log = LoggerFactory.getLogger(TransferService.class);

    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final LedgerEntryRepository entries;
    private final DomainEventRecorder events;
    private final TransactionTemplate tx;
    private final MeterRegistry meters;
    private final Timer transferTimer;

    public TransferService(AccountRepository accounts, TransferRepository transfers, LedgerEntryRepository entries,
                           DomainEventRecorder events, PlatformTransactionManager txManager, MeterRegistry meters) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.entries = entries;
        this.events = events;
        this.tx = new TransactionTemplate(txManager);
        this.meters = meters;
        this.transferTimer = Timer.builder("ledgerpay.transfer.duration")
                .description("Time to execute a transfer, including lock acquisition")
                .publishPercentileHistogram()
                .register(meters);
    }

    public TransferResult execute(TransferCommand command) {
        String fingerprint = command.fingerprint();

        Optional<TransferResult> previous = findPrevious(command, fingerprint);
        if (previous.isPresent()) {
            count(command.kind(), "replayed");
            return previous.get();
        }

        try {
            TransferResult result = transferTimer.record(() -> tx.execute(status -> doExecute(command, fingerprint)));
            count(command.kind(), result.replayed() ? "replayed" : "success");
            return result;
        } catch (DataIntegrityViolationException e) {
            // A concurrent request with the same Idempotency-Key committed first.
            return findPrevious(command, fingerprint).orElseThrow(() -> e);
        } catch (DomainException e) {
            count(command.kind(), e.code());
            throw e;
        }
    }

    private TransferResult doExecute(TransferCommand command, String fingerprint) {
        UUID sourceId = resolveSource(command);
        UUID destinationId = command.destinationAccountId();
        if (sourceId.equals(destinationId)) {
            throw new InvalidTransferException("Source and destination accounts must be different");
        }

        // Deterministic lock ordering prevents deadlocks between A->B and B->A transfers.
        List<UUID> lockOrder = sourceId.compareTo(destinationId) < 0
                ? List.of(sourceId, destinationId)
                : List.of(destinationId, sourceId);
        Account first = lock(lockOrder.get(0));
        Account second = lock(lockOrder.get(1));
        Account source = first.getId().equals(sourceId) ? first : second;
        Account destination = source == first ? second : first;

        // Re-check after acquiring locks: a duplicate may have committed while we were waiting.
        Optional<TransferResult> previous = findPrevious(command, fingerprint);
        if (previous.isPresent()) {
            return previous.get();
        }

        authorize(command, source, destination);

        Money amount = command.amount();
        if (!amount.currency().equals(source.getCurrency()) || !amount.currency().equals(destination.getCurrency())) {
            throw new CurrencyMismatchException(source.getCurrency(), amount.currency() + "/" + destination.getCurrency());
        }

        Transfer transfer = new Transfer(command.kind(), command.requestedBy(), sourceId, destinationId, amount,
                command.description(), command.idempotencyKey(), fingerprint);
        transfers.saveAndFlush(transfer);

        Money sourceBalance = source.debit(amount);
        Money destinationBalance = destination.credit(amount);
        entries.saveAll(List.of(
                LedgerEntry.debit(transfer, source, sourceBalance),
                LedgerEntry.credit(transfer, destination, destinationBalance)));

        events.record("Transfer", transfer.getId(), TransferCompletedEvent.from(transfer));
        log.info("Transfer {} completed: {} {} -> {}", transfer.getId(), amount, sourceId, destinationId);
        return new TransferResult(transfer, false);
    }

    private UUID resolveSource(TransferCommand command) {
        if (command.kind() == TransferKind.DEPOSIT) {
            // Resolve the id only; the account itself is loaded by the locking query below.
            return accounts.findIdsByTypeAndCurrency(AccountType.SYSTEM, command.amount().currency())
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new InvalidTransferException(
                            "Deposits in " + command.amount().currency() + " are not supported"));
        }
        if (command.sourceAccountId() == null) {
            throw new InvalidTransferException("Source account is required");
        }
        return command.sourceAccountId();
    }

    private void authorize(TransferCommand command, Account source, Account destination) {
        switch (command.kind()) {
            case DEPOSIT -> AccountService.requireOwnership(destination, command.requestedBy());
            case TRANSFER -> {
                AccountService.requireOwnership(source, command.requestedBy());
                if (destination.getType() == AccountType.SYSTEM) {
                    throw new InvalidTransferException("Transfers to system accounts are not allowed");
                }
            }
        }
    }

    private Account lock(UUID id) {
        return accounts.findByIdForUpdate(id).orElseThrow(() -> new AccountNotFoundException(id));
    }

    private Optional<TransferResult> findPrevious(TransferCommand command, String fingerprint) {
        return transfers.findByInitiatedByAndIdempotencyKey(command.requestedBy(), command.idempotencyKey())
                .map(existing -> {
                    if (!existing.getRequestHash().equals(fingerprint)) {
                        throw new IdempotencyConflictException(command.idempotencyKey());
                    }
                    return new TransferResult(existing, true);
                });
    }

    private void count(TransferKind kind, String outcome) {
        meters.counter("ledgerpay.transfers", "kind", kind.name(), "outcome", outcome).increment();
    }
}
