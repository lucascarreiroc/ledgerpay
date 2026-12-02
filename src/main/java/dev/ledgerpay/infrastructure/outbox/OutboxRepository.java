package dev.ledgerpay.infrastructure.outbox;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Locks a batch of pending events. The lock timeout of -2 is translated by Hibernate into
     * {@code FOR UPDATE SKIP LOCKED}, allowing several application instances to relay in parallel
     * without processing the same event twice.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("select e from OutboxEvent e where e.publishedAt is null and e.attempts < :maxAttempts order by e.createdAt")
    List<OutboxEvent> lockPendingBatch(@Param("maxAttempts") int maxAttempts, Limit limit);

    long countByPublishedAtIsNull();
}
