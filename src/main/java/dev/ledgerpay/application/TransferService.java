package dev.ledgerpay.application;

import dev.ledgerpay.domain.*;
import dev.ledgerpay.persistence.AccountRepository;
import dev.ledgerpay.persistence.ExchangeRateRepository;
import dev.ledgerpay.persistence.LedgerEntryRepository;
import dev.ledgerpay.persistence.TransferRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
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
 *   <li><b>Isolation</b>: every account the transfer touches (two, or four with a currency conversion) is
 *       locked with {@code SELECT ... FOR UPDATE} in ascending id order, which serializes concurrent
 *       transfers on the same accounts and makes deadlocks impossible.</li>
 *   <li><b>Balanced per currency</b>: a conversion goes through the bank's FX account of each currency,
 *       so the debits and credits of every currency still add up to zero.</li>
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
    private final ExchangeRateRepository rates;
    private final DomainEventRecorder events;
    private final TransactionTemplate tx;
    private final MeterRegistry meters;
    private final Timer transferTimer;

    public TransferService(AccountRepository accounts, TransferRepository transfers, LedgerEntryRepository entries,
                           ExchangeRateRepository rates, DomainEventRecorder events,
                           PlatformTransactionManager txManager, MeterRegistry meters) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.entries = entries;
        this.rates = rates;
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

        // An account's currency never changes, so it is safe to read before locking (id-only projection,
        // nothing enters the persistence context). It decides whether two or four accounts get locked.
        String destinationCurrency = accounts.findCurrencyById(destinationId)
                .orElseThrow(() -> new AccountNotFoundException(destinationId));
        Money amount = command.amount();
        Optional<Conversion> conversion = destinationCurrency.equals(amount.currency())
                ? Optional.empty()
                : Optional.of(prepareConversion(command, destinationCurrency));

        // Deterministic lock ordering over every touched account prevents deadlocks, including between
        // A->B and B->A transfers and between conversions sharing the FX accounts.
        SortedSet<UUID> lockOrder = new TreeSet<>(List.of(sourceId, destinationId));
        conversion.ifPresent(c -> lockOrder.addAll(List.of(c.fxIn(), c.fxOut())));
        Map<UUID, Account> locked = new HashMap<>();
        for (UUID id : lockOrder) {
            locked.put(id, lock(id));
        }
        Account source = locked.get(sourceId);
        Account destination = locked.get(destinationId);

        // Re-check after acquiring locks: a duplicate may have committed while we were waiting.
        Optional<TransferResult> previous = findPrevious(command, fingerprint);
        if (previous.isPresent()) {
            return previous.get();
        }

        authorize(command, source, destination);
        if (!amount.currency().equals(source.getCurrency())) {
            throw new CurrencyMismatchException(source.getCurrency(), amount.currency());
        }

        Transfer transfer = new Transfer(command.kind(), command.requestedBy(), sourceId, destinationId, amount,
                command.description(), command.idempotencyKey(), fingerprint);
        List<LedgerEntry> legs;
        if (conversion.isEmpty()) {
            transfers.saveAndFlush(transfer);
            legs = List.of(
                    LedgerEntry.debit(transfer, source, source.debit(amount)),
                    LedgerEntry.credit(transfer, destination, destination.credit(amount)));
        } else {
            Conversion c = conversion.get();
            Money converted = transfer.convertWith(c.rate());
            transfers.saveAndFlush(transfer);
            Account fxIn = locked.get(c.fxIn());
            Account fxOut = locked.get(c.fxOut());
            legs = List.of(
                    LedgerEntry.debit(transfer, source, amount, source.debit(amount)),
                    LedgerEntry.credit(transfer, fxIn, amount, fxIn.credit(amount)),
                    LedgerEntry.debit(transfer, fxOut, converted, fxOut.debit(converted)),
                    LedgerEntry.credit(transfer, destination, converted, destination.credit(converted)));
        }
        entries.saveAll(legs);

        events.record("Transfer", transfer.getId(), TransferCompletedEvent.from(transfer));
        log.info("Transfer {} completed: {} {} -> {} {}", transfer.getId(), amount, sourceId,
                transfer.destinationAmount(), destinationId);
        return new TransferResult(transfer, false);
    }

    /** Validates the conversion and finds the FX accounts, before any lock is taken. */
    private Conversion prepareConversion(TransferCommand command, String destinationCurrency) {
        String sourceCurrency = command.amount().currency();
        if (command.kind() == TransferKind.DEPOSIT) {
            throw new CurrencyMismatchException(destinationCurrency, sourceCurrency);
        }
        ExchangeRate rate = rates.find(sourceCurrency, destinationCurrency)
                .orElseThrow(() -> new ExchangeRateUnavailableException(sourceCurrency, destinationCurrency));
        BigDecimal expected = command.expectedExchangeRate();
        if (expected != null && !rate.hasRate(expected)) {
            throw new ExchangeRateChangedException(sourceCurrency, destinationCurrency, expected, rate.getRate());
        }
        return new Conversion(rate, fxAccount(sourceCurrency), fxAccount(destinationCurrency));
    }

    private UUID fxAccount(String currency) {
        return accounts.findIdsByTypeAndCurrency(AccountType.FX, currency).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No FX account for " + currency));
    }

    /** @param fxIn receives the source currency; {@code fxOut} pays out the destination currency */
    private record Conversion(ExchangeRate rate, UUID fxIn, UUID fxOut) {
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
                if (destination.getType() != AccountType.CUSTOMER) {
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
