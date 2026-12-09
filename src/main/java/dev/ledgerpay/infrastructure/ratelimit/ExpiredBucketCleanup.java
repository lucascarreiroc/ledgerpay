package dev.ledgerpay.infrastructure.ratelimit;

import io.github.bucket4j.postgresql.PostgreSQLSelectForUpdateBasedProxyManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes bucket rows that have expired (idle long enough to be full again), in batches.
 * Bucket4j's delete uses SKIP LOCKED, so it never waits on a bucket a request is holding.
 */
@Component
@ConditionalOnProperty(name = "ledgerpay.rate-limit.store", havingValue = "postgres", matchIfMissing = true)
public class ExpiredBucketCleanup {

    private static final Logger log = LoggerFactory.getLogger(ExpiredBucketCleanup.class);
    static final int BATCH_SIZE = 1_000;

    private final PostgreSQLSelectForUpdateBasedProxyManager<String> buckets;

    public ExpiredBucketCleanup(PostgreSQLSelectForUpdateBasedProxyManager<String> buckets) {
        this.buckets = buckets;
    }

    /** @return how many rows were deleted */
    @Scheduled(fixedDelayString = "${ledgerpay.rate-limit.cleanup-interval:PT5M}")
    public int removeExpired() {
        int total = 0;
        int removed;
        do {
            removed = buckets.removeExpired(BATCH_SIZE);
            total += removed;
        } while (removed == BATCH_SIZE);
        if (total > 0) {
            log.debug("Removed {} expired rate limit buckets", total);
        }
        return total;
    }
}
