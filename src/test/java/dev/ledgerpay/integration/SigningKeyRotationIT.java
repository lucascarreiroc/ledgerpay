package dev.ledgerpay.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.ledgerpay.infrastructure.security.SigningKeyService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Drives key rotation with a controllable clock: a new key is published before it signs, tokens signed by
 * the previous key keep working until they expire, and only then is that key retired.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        // Own database: the moved clock must not rotate the keys of the other test contexts.
        "spring.datasource.url=jdbc:h2:mem:rotation;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "ledgerpay.jwt.ttl=PT15M",
        "ledgerpay.jwt.rotation-interval=PT1H",
        "ledgerpay.jwt.publish-delay=PT2M",
        "ledgerpay.jwt.refresh-interval=PT1M",
})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SigningKeyRotationIT extends ApiTestSupport {

    static final Instant START = Instant.parse("2030-01-01T00:30:00Z");
    static final String K0 = "2030-01-01T00:00:00Z";
    static final String K1 = "2030-01-01T01:00:00Z";
    static final String K2 = "2030-01-01T02:00:00Z";

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(START);
        }
    }

    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void set(String instant) {
            now = Instant.parse(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Autowired
    MutableClock clock;

    @Autowired
    SigningKeyService keys;

    @Autowired
    JdbcTemplate jdbc;

    String email;

    @Test
    @Order(1)
    void rotatesWithoutInvalidatingTokensInFlight() throws Exception {
        email = register();
        // On first start the only key signs right away.
        assertThat(kidsInJwks()).containsExactly(K0);

        clock.set("2030-01-01T00:59:00Z");
        String signedByK0 = login();
        assertThat(kidOf(signedByK0)).isEqualTo(K0);

        // New period: the next key is published at once but does not sign during the publish delay.
        clock.set("2030-01-01T01:00:30Z");
        keys.maintain();
        assertThat(kidsInJwks()).containsExactly(K0, K1);
        assertThat(kidOf(login())).isEqualTo(K0);

        clock.set("2030-01-01T01:03:00Z");
        keys.maintain();
        String signedByK1 = login();
        assertThat(kidOf(signedByK1)).isEqualTo(K1);
        // A token from before the switch still verifies, it is signed by a key that is still published.
        assertAccepted(signedByK0);
        assertAccepted(signedByK1);

        // K1 has signed for longer than the token lifetime (+ skew): nothing valid can carry K0 any more.
        clock.set("2030-01-01T01:10:00Z");
        String laterToken = login();
        clock.set("2030-01-01T01:19:00Z");
        keys.maintain();
        assertThat(kidsInJwks()).containsExactly(K1);
        assertAccepted(laterToken);
    }

    @Test
    @Order(2)
    void expiredTokensAndTokensFromUnknownKeysAreRejected() throws Exception {
        String token = login();
        clock.set("2030-01-01T01:40:00Z");
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        // Signed by a key LedgerPay never published, even with a kid it knows.
        var forged = new RSAKeyGenerator(2048).keyID(K1).generate();
        Instant now = clock.instant();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(K1).build(),
                new JWTClaimsSet.Builder().issuer("ledgerpay").subject(UUID.randomUUID().toString())
                        .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(600)))
                        .claim("roles", List.of("USER")).build());
        jwt.sign(new RSASSASigner(forged));
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + jwt.serialize()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @Order(3)
    void instancesRotatingAtTheSameTimeCreateASingleKey() throws Exception {
        clock.set("2030-01-01T02:00:05Z");
        int threads = 6;
        var start = new CountDownLatch(1);
        List<Future<Object>> runs = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                Callable<Object> call = () -> {
                    start.await();
                    keys.maintain();
                    return null;
                };
                runs.add(pool.submit(call));
            }
            start.countDown();
            for (var run : runs) {
                run.get(); // propagates any failure
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from signing_keys where kid = ?", Integer.class, K2))
                .isEqualTo(1);
        assertThat(kidsInJwks()).containsExactly(K1, K2);
    }

    @Test
    @Order(4)
    void jwksExposesOnlyPublicKeysAndPrivateKeysAreEncryptedAtRest() throws Exception {
        var response = mvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/jwk-set+json"))
                .andExpect(header().string("Cache-Control", "max-age=60, public"))
                .andReturn().getResponse().getContentAsString();
        for (JsonNode key : json.readTree(response).get("keys")) {
            assertThat(key.get("kty").asText()).isEqualTo("RSA");
            assertThat(key.get("alg").asText()).isEqualTo("RS256");
            assertThat(key.get("use").asText()).isEqualTo("sig");
            assertThat(key.has("d")).as("private exponent must never be published").isFalse();
        }
        String stored = jdbc.queryForObject("select private_key_encrypted from signing_keys where kid = ?",
                String.class, K2);
        // A PKCS#8 RSA key in base64 starts with "MII"; the stored value is AES-GCM output instead.
        assertThat(stored).doesNotStartWith("MII");
    }

    private String register() throws Exception {
        String address = "rotation-" + UUID.randomUUID() + "@test.dev";
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-password\"}".formatted(address)))
                .andExpect(status().isCreated());
        return address;
    }

    private String login() throws Exception {
        if (email == null) {
            email = register();
        }
        return login(email, "s3cret-password");
    }

    private List<String> kidsInJwks() throws Exception {
        JsonNode jwks = json.readTree(mvc.perform(get("/.well-known/jwks.json")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        List<String> kids = new ArrayList<>();
        jwks.get("keys").forEach(k -> kids.add(k.get("kid").asText()));
        return kids;
    }

    private static String kidOf(String token) throws Exception {
        return SignedJWT.parse(token).getHeader().getKeyID();
    }

    private void assertAccepted(String token) throws Exception {
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
    }

}
