package dev.ledgerpay.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.ledgerpay.application.LedgerIntegrityService;
import dev.ledgerpay.infrastructure.ratelimit.ExpiredBucketCleanup;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Runs the real migrations and a transfer against PostgreSQL. Skipped automatically when Docker is
 * unavailable (it always runs in CI).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestPropertySource(properties = {
        // The production bucket store, which H2 cannot host.
        "ledgerpay.rate-limit.store=postgres",
        "ledgerpay.rate-limit.policies.payments.capacity=3",
})
class PostgresIT extends ApiTestSupport {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    LedgerIntegrityService integrity;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ExpiredBucketCleanup cleanup;

    @Test
    void endToEndTransferOnPostgres() throws Exception {
        String alice = registerAndLogin();
        String bob = registerAndLogin();
        String from = openAccount(alice, "BRL");
        String to = openAccount(bob, "BRL");
        deposit(alice, from, "50.00");

        transfer(alice, UUID.randomUUID().toString(), from, to, "20.00").andExpect(status().isCreated());

        assertThat(getJson(bob, "/api/accounts/" + to).get("balance").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(integrity.check().healthy()).isTrue();
    }

    @Test
    void rateLimitBucketsLiveInPostgresSoEveryReplicaSharesThem() throws Exception {
        String alice = registerAndLogin();
        String account = openAccount(alice, "BRL");
        for (int i = 0; i < 3; i++) {
            deposit(alice, account, "1.00");
        }

        mvc.perform(post("/api/accounts/{id}/deposits", account).header("Authorization", "Bearer " + alice)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1.00,\"currency\":\"BRL\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "20"));

        Integer rows = jdbc.queryForObject(
                "select count(*) from rate_limit_buckets where id like 'payments:%' and state is not null"
                        + " and expires_at > extract(epoch from now()) * 1000", Integer.class);
        assertThat(rows).isGreaterThanOrEqualTo(1);
    }

    @Test
    void cleanupDeletesOnlyExpiredBuckets() {
        long now = System.currentTimeMillis();
        jdbc.update("insert into rate_limit_buckets(id, state, expires_at) values (?, null, ?), (?, null, ?)",
                "api:expired-" + UUID.randomUUID(), now - 60_000, "api:live-" + UUID.randomUUID(), now + 60_000);

        assertThat(cleanup.removeExpired()).isGreaterThanOrEqualTo(1);

        assertThat(jdbc.queryForObject("select count(*) from rate_limit_buckets where expires_at < ?",
                Integer.class, now)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from rate_limit_buckets where id like 'api:live-%'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void conversionOnPostgresKeepsEveryCurrencyBalanced() throws Exception {
        String alice = registerAndLogin();
        String bob = registerAndLogin();
        String from = openAccount(alice, "BRL");
        String to = openAccount(bob, "EUR");
        deposit(alice, from, "40.00");

        transfer(alice, UUID.randomUUID().toString(), from, to, "20.00").andExpect(status().isCreated());

        assertThat(getJson(bob, "/api/accounts/" + to).get("balance").decimalValue()).isEqualByComparingTo("3.30");
        var row = jdbc.queryForMap("select destination_amount_minor, destination_currency, exchange_rate"
                + " from transfers where destination_account_id = ?::uuid", to);
        assertThat(row.get("destination_amount_minor")).isEqualTo(330L);
        assertThat(row.get("destination_currency")).isEqualTo("EUR");
        assertThat((java.math.BigDecimal) row.get("exchange_rate")).isEqualByComparingTo("0.165");
        assertThat(integrity.check().healthy()).isTrue();
        // The new CHECK constraint still protects customer balances.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                "update accounts set balance_minor = -1 where id = ?::uuid", to))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void refreshTokenRotationAndReuseDetectionOnPostgres() throws Exception {
        String email = "pg-refresh-" + UUID.randomUUID() + "@test.dev";
        mvc.perform(post("/api/auth/register").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-password\"}".formatted(email)))
                .andExpect(status().isCreated());
        String first = json.readTree(mvc.perform(post("/api/auth/login")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-password\"}".formatted(email)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get("refreshToken").asText();

        String second = json.readTree(refresh(first).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("refreshToken").asText();
        refresh(first).andExpect(status().isUnauthorized());
        // The revocation was committed even though the request failed.
        refresh(second).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("select count(*) from signing_keys", Integer.class)).isPositive();
    }

    private org.springframework.test.web.servlet.ResultActions refresh(String token) throws Exception {
        return mvc.perform(post("/api/auth/refresh").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"%s\"}".formatted(token)));
    }
}
