package dev.ledgerpay.infrastructure.ratelimit;

import dev.ledgerpay.application.RateLimitPolicy;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * {@code ledgerpay.rate-limit.*}. Each policy is a token bucket: up to {@code capacity} requests in a burst,
 * refilled gradually so that {@code capacity} more become available every {@code refill-period}.
 */
@Validated
@ConfigurationProperties(prefix = "ledgerpay.rate-limit")
public record RateLimitProperties(Boolean enabled, Store store, Map<RateLimitPolicy, Limit> policies) {

    /** Where bucket state lives: POSTGRES is shared by every replica, MEMORY only by one process. */
    public enum Store { POSTGRES, MEMORY }

    public record Limit(Long capacity, Duration refillPeriod) {

        public Limit {
            if (capacity != null && capacity < 1) {
                throw new IllegalArgumentException("Rate limit capacity must be at least 1");
            }
            if (refillPeriod != null && (refillPeriod.isZero() || refillPeriod.isNegative())) {
                throw new IllegalArgumentException("Rate limit refill period must be positive");
            }
        }

        Limit withDefaults(Limit defaults) {
            return new Limit(capacity != null ? capacity : defaults.capacity(),
                    refillPeriod != null ? refillPeriod : defaults.refillPeriod());
        }
    }

    static final Map<RateLimitPolicy, Limit> DEFAULTS = Map.of(
            RateLimitPolicy.LOGIN, new Limit(5L, Duration.ofMinutes(5)),
            RateLimitPolicy.PAYMENTS, new Limit(20L, Duration.ofMinutes(1)),
            RateLimitPolicy.API, new Limit(120L, Duration.ofMinutes(1)));

    public RateLimitProperties {
        enabled = enabled == null || enabled;
        store = store == null ? Store.POSTGRES : store;
        // Any policy, or any half of one, that is not configured falls back to its default.
        Map<RateLimitPolicy, Limit> merged = new EnumMap<>(RateLimitPolicy.class);
        for (RateLimitPolicy policy : RateLimitPolicy.values()) {
            Limit configured = policies == null ? null : policies.get(policy);
            Limit defaults = DEFAULTS.get(policy);
            merged.put(policy, configured == null ? defaults : configured.withDefaults(defaults));
        }
        policies = Map.copyOf(merged);
    }

    public @NotNull Limit limit(RateLimitPolicy policy) {
        return policies.get(policy);
    }
}
