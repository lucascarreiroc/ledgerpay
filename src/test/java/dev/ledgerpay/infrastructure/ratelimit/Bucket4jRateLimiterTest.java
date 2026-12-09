package dev.ledgerpay.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.github.benmanes.caffeine.cache.Caffeine;
import dev.ledgerpay.application.RateLimitDecision;
import dev.ledgerpay.application.RateLimitPolicy;
import io.github.bucket4j.TimeMeter;
import io.github.bucket4j.caffeine.Bucket4jCaffeine;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class Bucket4jRateLimiterTest {

    /**
     * Manual clock: refill is tested by moving time forward, not by sleeping. Bucket4j only accepts
     * wall-clock time in distributed stores, so it starts at a real instant and claims to be one.
     */
    static final class FakeClock implements TimeMeter {
        final AtomicLong nanos = new AtomicLong(TimeUnit.MILLISECONDS.toNanos(
                Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()));

        @Override
        public long currentTimeNanos() {
            return nanos.get();
        }

        @Override
        public boolean isWallClockBased() {
            return true;
        }

        void advance(Duration duration) {
            nanos.addAndGet(duration.toNanos());
        }
    }

    final FakeClock clock = new FakeClock();
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    Bucket4jRateLimiter limiter;

    @BeforeEach
    void setUp() {
        limiter = limiter(true, memoryBuckets());
    }

    @Test
    void allowsABurstUpToCapacityThenRejects() {
        for (int i = 2; i >= 0; i--) {
            RateLimitDecision decision = limiter.tryAcquire(RateLimitPolicy.PAYMENTS, "alice");
            assertThat(decision.allowed()).isTrue();
            assertThat(decision.limit()).isEqualTo(3);
            assertThat(decision.remaining()).isEqualTo(i);
        }

        RateLimitDecision rejected = limiter.tryAcquire(RateLimitPolicy.PAYMENTS, "alice");

        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.remaining()).isZero();
        // 3 per minute refilled gradually: the next one is available after 20 seconds.
        assertThat(rejected.retryAfterSeconds()).isEqualTo(20);
        assertThat(meters.counter("ledgerpay.rate_limit.requests", "policy", "PAYMENTS", "outcome", "rejected")
                .count()).isEqualTo(1);
    }

    @Test
    void refillsGraduallyOverTime() {
        exhaust(RateLimitPolicy.PAYMENTS, "alice", 3);

        clock.advance(Duration.ofSeconds(19));
        assertThat(limiter.tryAcquire(RateLimitPolicy.PAYMENTS, "alice").allowed()).isFalse();

        clock.advance(Duration.ofSeconds(1));
        assertThat(limiter.tryAcquire(RateLimitPolicy.PAYMENTS, "alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire(RateLimitPolicy.PAYMENTS, "alice").allowed()).isFalse();
    }

    @Test
    void keysAndPoliciesHaveIndependentBudgets() {
        exhaust(RateLimitPolicy.PAYMENTS, "alice", 3);

        assertThat(limiter.tryAcquire(RateLimitPolicy.PAYMENTS, "bob").allowed()).isTrue();
        assertThat(limiter.tryAcquire(RateLimitPolicy.API, "alice").allowed()).isTrue();
    }

    @Test
    void retryAfterIsRoundedUpToWholeSeconds() {
        exhaust(RateLimitPolicy.LOGIN, "alice@example.com", 2);
        clock.advance(Duration.ofMillis(100));

        // 2 per 5 minutes: one token every 150 s; 149.9 s left rounds up to 150.
        assertThat(limiter.tryAcquire(RateLimitPolicy.LOGIN, "alice@example.com").retryAfterSeconds())
                .isEqualTo(150);
    }

    @Test
    void disabledLimiterAllowsEverything() {
        limiter = limiter(false, memoryBuckets());

        for (int i = 0; i < 10; i++) {
            assertThat(limiter.tryAcquire(RateLimitPolicy.PAYMENTS, "alice").allowed()).isTrue();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void failsOpenWhenTheStoreIsUnavailable() {
        ProxyManager<String> broken = mock(ProxyManager.class);
        when(broken.getProxy(anyString(), any())).thenThrow(new IllegalStateException("database is down"));
        limiter = limiter(true, broken);

        RateLimitDecision decision = limiter.tryAcquire(RateLimitPolicy.PAYMENTS, "alice");

        assertThat(decision.allowed()).isTrue();
        assertThat(meters.counter("ledgerpay.rate_limit.requests", "policy", "PAYMENTS", "outcome", "error")
                .count()).isEqualTo(1);
    }

    @Test
    void unconfiguredPoliciesAndFieldsFallBackToDefaults() {
        var properties = new RateLimitProperties(null, null,
                Map.of(RateLimitPolicy.PAYMENTS, new RateLimitProperties.Limit(3L, null)));

        assertThat(properties.enabled()).isTrue();
        assertThat(properties.store()).isEqualTo(RateLimitProperties.Store.POSTGRES);
        assertThat(properties.limit(RateLimitPolicy.PAYMENTS))
                .isEqualTo(new RateLimitProperties.Limit(3L, Duration.ofMinutes(1)));
        assertThat(properties.limit(RateLimitPolicy.LOGIN)).isEqualTo(RateLimitProperties.DEFAULTS.get(RateLimitPolicy.LOGIN));
    }

    @Test
    void rejectsNonsensicalLimitsAtStartup() {
        assertThatThrownBy(() -> new RateLimitProperties.Limit(0L, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitProperties.Limit(5L, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitProperties.Limit(5L, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void exhaust(RateLimitPolicy policy, String key, int times) {
        for (int i = 0; i < times; i++) {
            assertThat(limiter.tryAcquire(policy, key).allowed()).isTrue();
        }
    }

    private ProxyManager<String> memoryBuckets() {
        return Bucket4jCaffeine.<String>builderFor(Caffeine.newBuilder()).clientClock(clock).build();
    }

    private Bucket4jRateLimiter limiter(boolean enabled, ProxyManager<String> buckets) {
        var properties = new RateLimitProperties(enabled, RateLimitProperties.Store.MEMORY, Map.of(
                RateLimitPolicy.PAYMENTS, new RateLimitProperties.Limit(3L, Duration.ofMinutes(1)),
                RateLimitPolicy.API, new RateLimitProperties.Limit(3L, Duration.ofMinutes(1)),
                RateLimitPolicy.LOGIN, new RateLimitProperties.Limit(2L, Duration.ofMinutes(5))));
        return new Bucket4jRateLimiter(buckets, properties, meters);
    }
}
