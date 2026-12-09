package dev.ledgerpay.infrastructure.ratelimit;

import dev.ledgerpay.application.RateLimitDecision;
import dev.ledgerpay.application.RateLimitPolicy;
import dev.ledgerpay.application.RateLimiter;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Token buckets via Bucket4j. The bucket key is {@code "<policy>:<key>"}, e.g. {@code "payments:<user id>"}.
 *
 * <p>Fails open: if the bucket store is unreachable the request is let through and the error is counted.
 * Rate limiting protects capacity; it should not become a way for a storage hiccup to take the API down.
 */
public class Bucket4jRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(Bucket4jRateLimiter.class);

    private final ProxyManager<String> buckets;
    private final RateLimitProperties properties;
    private final Map<RateLimitPolicy, BucketConfiguration> configurations = new EnumMap<>(RateLimitPolicy.class);
    private final MeterRegistry meters;

    public Bucket4jRateLimiter(ProxyManager<String> buckets, RateLimitProperties properties, MeterRegistry meters) {
        this.buckets = buckets;
        this.properties = properties;
        this.meters = meters;
        for (RateLimitPolicy policy : RateLimitPolicy.values()) {
            RateLimitProperties.Limit limit = properties.limit(policy);
            configurations.put(policy, BucketConfiguration.builder()
                    .addLimit(bandwidth -> bandwidth.capacity(limit.capacity())
                            .refillGreedy(limit.capacity(), limit.refillPeriod()))
                    .build());
        }
    }

    @Override
    public RateLimitDecision tryAcquire(RateLimitPolicy policy, String key) {
        long capacity = properties.limit(policy).capacity();
        if (!properties.enabled()) {
            return RateLimitDecision.allowed(capacity, capacity);
        }
        RateLimitDecision decision;
        try {
            ConsumptionProbe probe = buckets
                    .getProxy(policy.name().toLowerCase() + ":" + key, () -> configurations.get(policy))
                    .tryConsumeAndReturnRemaining(1);
            decision = probe.isConsumed()
                    ? RateLimitDecision.allowed(capacity, probe.getRemainingTokens())
                    : RateLimitDecision.rejected(capacity, ceilSeconds(probe.getNanosToWaitForRefill()));
        } catch (RuntimeException e) {
            log.warn("Rate limit store unavailable, letting the request through: {}", e.toString());
            count(policy, "error");
            return RateLimitDecision.allowed(capacity, capacity);
        }
        count(policy, decision.allowed() ? "allowed" : "rejected");
        return decision;
    }

    private static long ceilSeconds(long nanos) {
        return (nanos + TimeUnit.SECONDS.toNanos(1) - 1) / TimeUnit.SECONDS.toNanos(1);
    }

    private void count(RateLimitPolicy policy, String outcome) {
        meters.counter("ledgerpay.rate_limit.requests", "policy", policy.name(), "outcome", outcome).increment();
    }
}
