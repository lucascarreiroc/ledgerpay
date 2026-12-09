package dev.ledgerpay.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import dev.ledgerpay.application.LedgerIntegrityService;
import dev.ledgerpay.application.TransferCommand;
import dev.ledgerpay.application.TransferService;
import dev.ledgerpay.domain.Money;
import dev.ledgerpay.domain.TransferKind;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.ResultActions;

/** Transfers between accounts in different currencies, seen through the API and the ledger. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CurrencyConversionIT extends ApiTestSupport {

    @Autowired
    LedgerIntegrityService integrity;

    @Autowired
    TransferService transfers;

    String alice;
    String bob;
    String aliceBrl;
    String bobUsd;

    @BeforeEach
    void setUp() throws Exception {
        alice = registerAndLogin();
        bob = registerAndLogin();
        aliceBrl = openAccount(alice, "BRL");
        bobUsd = openAccount(bob, "USD");
        deposit(alice, aliceBrl, "100.00");
    }

    @AfterEach
    void restoreSeededRate() throws Exception {
        setRate("BRL", "USD", "0.18").andExpect(status().isOk());
    }

    @Test
    void convertsAtTheCurrentRateAndReportsBothLegs() throws Exception {
        crossTransfer(alice, aliceBrl, bobUsd, "50.00", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(50.00))
                .andExpect(jsonPath("$.currency").value("BRL"))
                .andExpect(jsonPath("$.destinationAmount").value(9.00))
                .andExpect(jsonPath("$.destinationCurrency").value("USD"))
                .andExpect(jsonPath("$.exchangeRate").value(0.18));

        assertThat(balance(alice, aliceBrl)).isEqualByComparingTo("50.00");
        assertThat(balance(bob, bobUsd)).isEqualByComparingTo("9.00");

        // Each side sees one line, in its own currency.
        JsonNode bobStatement = getJson(bob, "/api/accounts/" + bobUsd + "/statement").get("content");
        assertThat(bobStatement).hasSize(1);
        assertThat(bobStatement.get(0).get("amount").decimalValue()).isEqualByComparingTo("9.00");
        assertThat(bobStatement.get(0).get("currency").asText()).isEqualTo("USD");

        // Debits equal credits in BRL and in USD separately.
        assertThat(integrity.check().healthy()).isTrue();
    }

    @Test
    void sameCurrencyTransfersReportNoRate() throws Exception {
        String bobBrl = openAccount(bob, "BRL");

        crossTransfer(alice, aliceBrl, bobBrl, "10.00", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.destinationAmount").value(10.00))
                .andExpect(jsonPath("$.destinationCurrency").value("BRL"))
                .andExpect(jsonPath("$.exchangeRate").doesNotExist());
    }

    @Test
    void refusesWhenTheRateTheUserSawIsNoLongerValid() throws Exception {
        setRate("BRL", "USD", "0.17").andExpect(status().isOk());

        crossTransfer(alice, aliceBrl, bobUsd, "50.00", "0.18")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("exchange-rate-changed"))
                .andExpect(jsonPath("$.currentRate").value(0.17));

        assertThat(balance(alice, aliceBrl)).isEqualByComparingTo("100.00");
        assertThat(balance(bob, bobUsd)).isEqualByComparingTo("0.00");

        crossTransfer(alice, aliceBrl, bobUsd, "50.00", "0.17").andExpect(status().isCreated());
        assertThat(balance(bob, bobUsd)).isEqualByComparingTo("8.50");
    }

    @Test
    void ratesAreListedForEveryoneButOnlyAdminsChangeThem() throws Exception {
        JsonNode rates = getJson(alice, "/api/exchange-rates");
        assertThat(rates).hasSize(6);
        assertThat(rates.findValuesAsText("base")).contains("BRL", "USD", "EUR");

        mvc.perform(put("/api/admin/exchange-rates/BRL/USD").header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"rate\":1}"))
                .andExpect(status().isForbidden());
        setRate("BRL", "USD", "0").andExpect(status().isBadRequest());
        setRate("BRL", "BRL", "1").andExpect(status().isUnprocessableEntity());
        setRate("BRL", "USD", "0.1925")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rate").value(0.1925));
    }

    @Test
    void conversionsInBothDirectionsAtOnceNeitherDeadlockNorUnbalanceTheLedger() throws Exception {
        mvc.perform(post("/api/accounts/{id}/deposits", bobUsd).header("Authorization", "Bearer " + bob)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00,\"currency\":\"USD\"}"))
                .andExpect(status().isCreated());
        UUID aliceId = userId(alice);
        UUID bobId = userId(bob);

        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            tasks.add(() -> transfers.execute(new TransferCommand(aliceId, TransferKind.TRANSFER,
                    UUID.fromString(aliceBrl), UUID.fromString(bobUsd), new Money(100, "BRL"), null,
                    UUID.randomUUID().toString())));
            tasks.add(() -> transfers.execute(new TransferCommand(bobId, TransferKind.TRANSFER,
                    UUID.fromString(bobUsd), UUID.fromString(aliceBrl), new Money(100, "USD"), null,
                    UUID.randomUUID().toString())));
        }
        runConcurrently(tasks);

        // alice: 100 - 25 x 1.00 + 25 x 5.45 = 211.25 BRL; bob: 100 + 25 x 0.18 - 25 x 1.00 = 79.50 USD
        assertThat(balance(alice, aliceBrl)).isEqualByComparingTo("211.25");
        assertThat(balance(bob, bobUsd)).isEqualByComparingTo("79.50");
        assertThat(integrity.check().healthy()).isTrue();
    }

    private ResultActions crossTransfer(String token, String from, String to, String amount, String expectedRate)
            throws Exception {
        String rate = expectedRate == null ? "" : ",\"expectedExchangeRate\":" + expectedRate;
        return mvc.perform(post("/api/transfers").header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sourceAccountId\":\"%s\",\"destinationAccountId\":\"%s\",\"amount\":%s,\"currency\":\"BRL\"%s}"
                        .formatted(from, to, amount, rate)));
    }

    private ResultActions setRate(String base, String quote, String rate) throws Exception {
        return mvc.perform(put("/api/admin/exchange-rates/{base}/{quote}", base, quote)
                .header("Authorization", "Bearer " + login("admin@ledgerpay.dev", "admin-password"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rate\":" + rate + "}"));
    }

    private BigDecimal balance(String token, String account) throws Exception {
        return getJson(token, "/api/accounts/" + account).get("balance").decimalValue();
    }

    private UUID userId(String token) throws Exception {
        String payload = new String(java.util.Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        return UUID.fromString(json.readTree(payload).get("sub").asText());
    }

    private static void runConcurrently(List<Callable<Object>> tasks) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(16)) {
            List<Future<Object>> futures = tasks.stream()
                    .map(t -> pool.submit(() -> {
                        start.await();
                        return t.call();
                    }))
                    .toList();
            start.countDown();
            for (Future<Object> f : futures) {
                f.get();
            }
        }
    }
}
