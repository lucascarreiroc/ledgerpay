package dev.ledgerpay.infrastructure.ratelimit;

import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.caffeine.Bucket4jCaffeine;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.jdbc.PrimaryKeyMapper;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.postgresql.Bucket4jPostgreSQL;
import io.github.bucket4j.postgresql.PostgreSQLSelectForUpdateBasedProxyManager;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RateLimitConfig {

    /**
     * A bucket that has been idle long enough to be full again carries no information, so it can be
     * dropped; the next request simply starts a fresh, full bucket.
     */
    private static final ExpirationAfterWriteStrategy DROP_WHEN_FULL =
            ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(10));

    @Bean
    Bucket4jRateLimiter rateLimiter(ProxyManager<String> buckets, RateLimitProperties properties,
                                    MeterRegistry meters) {
        return new Bucket4jRateLimiter(buckets, properties, meters);
    }

    /** Default: buckets in PostgreSQL rows locked with SELECT ... FOR UPDATE, shared by every replica. */
    @Bean
    @ConditionalOnProperty(name = "ledgerpay.rate-limit.store", havingValue = "postgres", matchIfMissing = true)
    PostgreSQLSelectForUpdateBasedProxyManager<String> postgresBuckets(DataSource dataSource) {
        return Bucket4jPostgreSQL.selectForUpdateBasedBuilder(dataSource)
                .primaryKeyMapper(PrimaryKeyMapper.STRING)
                .table("rate_limit_buckets")
                .idColumn("id")
                .stateColumn("state")
                .expiresAtColumn("expires_at")
                .expirationAfterWrite(DROP_WHEN_FULL)
                .build();
    }

    /** In-process buckets: for a single instance, or tests on databases other than PostgreSQL. */
    @Bean
    @ConditionalOnProperty(name = "ledgerpay.rate-limit.store", havingValue = "memory")
    ProxyManager<String> memoryBuckets() {
        return Bucket4jCaffeine.<String>builderFor(Caffeine.newBuilder().maximumSize(100_000))
                .expirationAfterWrite(DROP_WHEN_FULL)
                .build();
    }
}
