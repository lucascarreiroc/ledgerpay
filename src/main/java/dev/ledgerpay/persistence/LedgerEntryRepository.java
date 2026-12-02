package dev.ledgerpay.persistence;

import dev.ledgerpay.domain.LedgerEntry;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    Page<LedgerEntry> findByAccountId(UUID accountId, Pageable pageable);

    /** Sum of signed entries per currency. In a healthy double-entry ledger every row is zero. */
    @Query("""
            select e.currency as currency,
                   sum(case when e.direction = dev.ledgerpay.domain.EntryDirection.CREDIT
                            then e.amountMinor else -e.amountMinor end) as net
            from LedgerEntry e group by e.currency
            """)
    List<CurrencyNet> netByCurrency();

    /** Accounts whose cached balance diverges from the sum of their ledger entries. */
    @Query("""
            select a.id as accountId, a.balanceMinor as cachedBalance,
                   coalesce(sum(case when e.direction = dev.ledgerpay.domain.EntryDirection.CREDIT
                                     then e.amountMinor else -e.amountMinor end), 0) as ledgerBalance
            from Account a left join LedgerEntry e on e.accountId = a.id
            group by a.id, a.balanceMinor
            having a.balanceMinor <> coalesce(sum(case when e.direction = dev.ledgerpay.domain.EntryDirection.CREDIT
                                     then e.amountMinor else -e.amountMinor end), 0)
            """)
    List<BalanceMismatch> findBalanceMismatches();

    interface CurrencyNet {
        String getCurrency();
        Long getNet();
    }

    interface BalanceMismatch {
        UUID getAccountId();
        Long getCachedBalance();
        Long getLedgerBalance();
    }
}
