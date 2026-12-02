package dev.ledgerpay.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.ledgerpay.application.LedgerIntegrityService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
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
class PostgresIT extends ApiTestSupport {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    LedgerIntegrityService integrity;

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
}
