package dev.ledgerpay.application;

import dev.ledgerpay.persistence.LedgerEntryRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Continuously verifies the two fundamental ledger invariants:
 * <ol>
 *   <li>For every currency, the sum of all debits equals the sum of all credits.</li>
 *   <li>Every account's cached balance equals the sum of its ledger entries.</li>
 * </ol>
 * The result is exposed via the admin API and as the {@code ledgerpay.ledger.healthy} gauge for alerting.
 */
@Service
public class LedgerIntegrityService {

    private static final Logger log = LoggerFactory.getLogger(LedgerIntegrityService.class);

    private final LedgerEntryRepository entries;
    private final AtomicInteger healthy = new AtomicInteger(1);

    public LedgerIntegrityService(LedgerEntryRepository entries, MeterRegistry meters) {
        this.entries = entries;
        Gauge.builder("ledgerpay.ledger.healthy", healthy, AtomicInteger::get)
                .description("1 when all ledger invariants hold, 0 otherwise")
                .register(meters);
    }

    @Transactional(readOnly = true)
    public IntegrityReport check() {
        List<CurrencyTotal> totals = entries.netByCurrency().stream()
                .map(n -> new CurrencyTotal(n.getCurrency(), n.getNet()))
                .toList();
        List<Mismatch> mismatches = entries.findBalanceMismatches().stream()
                .map(m -> new Mismatch(m.getAccountId(), m.getCachedBalance(), m.getLedgerBalance()))
                .toList();
        boolean ok = totals.stream().allMatch(t -> t.netMinor() == 0) && mismatches.isEmpty();
        healthy.set(ok ? 1 : 0);
        return new IntegrityReport(ok, totals, mismatches, Instant.now());
    }

    @Scheduled(fixedDelayString = "${ledgerpay.integrity.check-interval:PT5M}", initialDelayString = "PT30S")
    public void scheduledCheck() {
        IntegrityReport report = check();
        if (!report.healthy()) {
            log.error("LEDGER INTEGRITY VIOLATION: {}", report);
        }
    }

    public record IntegrityReport(boolean healthy, List<CurrencyTotal> currencies, List<Mismatch> mismatches,
                                  Instant checkedAt) {
    }

    public record CurrencyTotal(String currency, long netMinor) {
    }

    public record Mismatch(UUID accountId, long cachedBalanceMinor, long ledgerBalanceMinor) {
    }
}
