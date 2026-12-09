package dev.ledgerpay.infrastructure.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param secret          master secret that encrypts the private signing keys stored in the database
 * @param ttl             access token lifetime
 * @param rotationInterval how often a new signing key is generated
 * @param publishDelay    how long a new key is published (in the JWKS) before it signs anything, so every
 *                        instance and every client that caches the JWKS knows it before its first token
 * @param refreshInterval how often each instance reloads the keys from the database
 */
@Validated
@ConfigurationProperties(prefix = "ledgerpay.jwt")
public record JwtProperties(
        @NotBlank @Size(min = 32, message = "JWT secret must have at least 256 bits") String secret,
        @NotBlank String issuer,
        Duration ttl,
        Duration rotationInterval,
        Duration publishDelay,
        Duration refreshInterval) {

    public JwtProperties {
        ttl = ttl == null ? Duration.ofMinutes(15) : ttl;
        rotationInterval = rotationInterval == null ? Duration.ofDays(1) : rotationInterval;
        publishDelay = publishDelay == null ? Duration.ofMinutes(5) : publishDelay;
        refreshInterval = refreshInterval == null ? Duration.ofMinutes(1) : refreshInterval;
        if (publishDelay.compareTo(refreshInterval) <= 0) {
            throw new IllegalArgumentException("publish-delay must be longer than refresh-interval, "
                    + "otherwise an instance could receive a token signed with a key it has not loaded yet");
        }
        if (rotationInterval.compareTo(publishDelay) <= 0) {
            throw new IllegalArgumentException("rotation-interval must be longer than publish-delay");
        }
    }
}
