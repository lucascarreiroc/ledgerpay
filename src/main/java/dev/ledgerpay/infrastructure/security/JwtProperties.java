package dev.ledgerpay.infrastructure.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "ledgerpay.jwt")
public record JwtProperties(
        @NotBlank @Size(min = 32, message = "JWT secret must have at least 256 bits") String secret,
        @NotBlank String issuer,
        Duration ttl) {

    public JwtProperties {
        if (ttl == null) {
            ttl = Duration.ofMinutes(30);
        }
    }
}
