package dev.ledgerpay.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class KeyEncryptorTest {

    static final String SECRET = "a-master-secret-with-at-least-32-chars";
    static final byte[] PLAINTEXT = "private key bytes".getBytes(StandardCharsets.UTF_8);

    @Test
    void roundTripsAndUsesAFreshIvEveryTime() {
        var encryptor = new KeyEncryptor(SECRET);

        String first = encryptor.encrypt(PLAINTEXT);
        String second = encryptor.encrypt(PLAINTEXT);

        assertThat(first).isNotEqualTo(second);
        assertThat(encryptor.decrypt(first)).isEqualTo(PLAINTEXT);
        assertThat(encryptor.decrypt(second)).isEqualTo(PLAINTEXT);
    }

    @Test
    void rejectsAWrongSecret() {
        String encrypted = new KeyEncryptor(SECRET).encrypt(PLAINTEXT);

        assertThatThrownBy(() -> new KeyEncryptor(SECRET + "-other").decrypt(encrypted))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsTamperedCiphertext() {
        var encryptor = new KeyEncryptor(SECRET);
        byte[] bytes = Base64.getDecoder().decode(encryptor.encrypt(PLAINTEXT));
        bytes[bytes.length - 1] ^= 1;

        assertThatThrownBy(() -> encryptor.decrypt(Base64.getEncoder().encodeToString(bytes)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void jwtPropertiesRejectTimingsThatWouldBreakRotation() {
        assertThatThrownBy(() -> new JwtProperties(SECRET, "ledgerpay", null, null,
                Duration.ofSeconds(30), Duration.ofMinutes(1)))
                .hasMessageContaining("publish-delay");
        assertThatThrownBy(() -> new JwtProperties(SECRET, "ledgerpay", null, Duration.ofMinutes(5),
                Duration.ofMinutes(10), null))
                .hasMessageContaining("rotation-interval");
        assertThat(new JwtProperties(SECRET, "ledgerpay", null, null, null, null).ttl())
                .isEqualTo(Duration.ofMinutes(15));
    }
}
