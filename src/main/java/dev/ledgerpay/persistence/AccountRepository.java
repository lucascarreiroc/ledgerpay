package dev.ledgerpay.persistence;

import dev.ledgerpay.domain.Account;
import dev.ledgerpay.domain.AccountType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    /** SELECT ... FOR UPDATE. Callers must lock accounts in a deterministic order to avoid deadlocks. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") UUID id);

    List<Account> findByOwnerIdOrderByCreatedAtAsc(UUID ownerId);

    /**
     * Returns only the id, on purpose: loading the entity here would put it in the persistence context
     * unlocked, and the later {@link #findByIdForUpdate} would hand back that cached copy with a stale
     * {@code @Version} instead of the row it just locked.
     */
    @Query("select a.id from Account a where a.type = :type and a.currency = :currency order by a.createdAt")
    List<UUID> findIdsByTypeAndCurrency(@Param("type") AccountType type, @Param("currency") String currency);

    /**
     * Currency only, for the same reason as {@link #findIdsByTypeAndCurrency}: the transfer needs to know
     * which accounts it will lock before locking them, without loading any of them unlocked.
     */
    @Query("select a.currency from Account a where a.id = :id")
    Optional<String> findCurrencyById(@Param("id") UUID id);
}
