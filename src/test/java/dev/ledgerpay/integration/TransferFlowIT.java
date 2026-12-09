package dev.ledgerpay.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.ledgerpay.infrastructure.outbox.OutboxRelay;
import dev.ledgerpay.infrastructure.outbox.OutboxRepository;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "ledgerpay.outbox.relay-enabled=true")
class TransferFlowIT extends ApiTestSupport {

    @Autowired
    OutboxRelay relay;

    @Autowired
    OutboxRepository outbox;

    String alice;
    String bob;
    String aliceAccount;
    String bobAccount;

    @BeforeEach
    void setUp() throws Exception {
        alice = registerAndLogin();
        bob = registerAndLogin();
        aliceAccount = openAccount(alice, "BRL");
        bobAccount = openAccount(bob, "BRL");
        deposit(alice, aliceAccount, "100.00");
    }

    @Test
    void transfersMoneyAndWritesDoubleEntryStatement() throws Exception {
        transfer(alice, UUID.randomUUID().toString(), aliceAccount, bobAccount, "30.25")
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andExpect(jsonPath("$.amount").value(30.25));

        assertThat(getJson(alice, "/api/accounts/" + aliceAccount).get("balance").decimalValue())
                .isEqualByComparingTo("69.75");
        assertThat(getJson(bob, "/api/accounts/" + bobAccount).get("balance").decimalValue())
                .isEqualByComparingTo("30.25");

        var statement = getJson(alice, "/api/accounts/" + aliceAccount + "/statement");
        assertThat(statement.get("totalElements").asInt()).isEqualTo(2);
        assertThat(statement.get("content").get(0).get("direction").asText()).isEqualTo("DEBIT");
        assertThat(statement.get("content").get(0).get("balanceAfter").decimalValue()).isEqualByComparingTo("69.75");
    }

    @Test
    void retryWithSameIdempotencyKeyDoesNotChargeTwice() throws Exception {
        String key = UUID.randomUUID().toString();
        String firstId = json.readTree(transfer(alice, key, aliceAccount, bobAccount, "10")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("id").asText();

        transfer(alice, key, aliceAccount, bobAccount, "10")
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(firstId));

        assertThat(getJson(alice, "/api/accounts/" + aliceAccount).get("balance").decimalValue())
                .isEqualByComparingTo("90.00");
    }

    @Test
    void reusingIdempotencyKeyWithDifferentPayloadIsRejected() throws Exception {
        String key = UUID.randomUUID().toString();
        transfer(alice, key, aliceAccount, bobAccount, "10").andExpect(status().isCreated());

        transfer(alice, key, aliceAccount, bobAccount, "11")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("idempotency-conflict"));
    }

    @Test
    void rejectsTransferWithInsufficientFunds() throws Exception {
        transfer(alice, UUID.randomUUID().toString(), aliceAccount, bobAccount, "100.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("insufficient-funds"));

        assertThat(getJson(alice, "/api/accounts/" + aliceAccount).get("balance").decimalValue())
                .isEqualByComparingTo("100.00");
    }

    @Test
    void cannotMoveMoneyFromSomeoneElsesAccount() throws Exception {
        transfer(bob, UUID.randomUUID().toString(), aliceAccount, bobAccount, "1")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("account-access-denied"));
    }

    @Test
    void cannotReadSomeoneElsesAccount() throws Exception {
        mvc.perform(get("/api/accounts/" + aliceAccount).header("Authorization", "Bearer " + bob))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsAnAmountInAnotherCurrencyThanTheSourceAccount() throws Exception {
        String bobUsd = openAccount(bob, "USD");
        mvc.perform(post("/api/transfers").header("Authorization", "Bearer " + alice)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId":"%s","destinationAccountId":"%s","amount":1,"currency":"USD"}
                                """.formatted(aliceAccount, bobUsd)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("currency-mismatch"));
    }

    @Test
    void depositsAreNotConverted() throws Exception {
        String aliceUsd = openAccount(alice, "USD");
        mvc.perform(post("/api/accounts/{id}/deposits", aliceUsd).header("Authorization", "Bearer " + alice)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10,\"currency\":\"BRL\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("currency-mismatch"));
    }

    @Test
    void validatesRequestBody() throws Exception {
        transfer(alice, UUID.randomUUID().toString(), aliceAccount, bobAccount, "-5")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation-error"))
                .andExpect(jsonPath("$.errors.amount").exists());
    }

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/accounts")).andExpect(status().isUnauthorized());
    }

    @Test
    void onlyAdminsCanCheckLedgerIntegrity() throws Exception {
        mvc.perform(get("/api/admin/ledger/integrity").header("Authorization", "Bearer " + alice))
                .andExpect(status().isForbidden());

        String admin = login("admin@ledgerpay.dev", "admin-password");
        transfer(alice, UUID.randomUUID().toString(), aliceAccount, bobAccount, "42").andExpect(status().isCreated());

        var report = getJson(admin, "/api/admin/ledger/integrity");
        assertThat(report.get("healthy").asBoolean()).isTrue();
        assertThat(report.get("mismatches")).isEmpty();
    }

    @Test
    void completedTransfersArePublishedThroughTheOutbox() throws Exception {
        transfer(alice, UUID.randomUUID().toString(), aliceAccount, bobAccount, "5").andExpect(status().isCreated());
        assertThat(outbox.countByPublishedAtIsNull()).isPositive();

        while (relay.relay() > 0) {
            // drain
        }

        assertThat(outbox.countByPublishedAtIsNull()).isZero();
    }
}
