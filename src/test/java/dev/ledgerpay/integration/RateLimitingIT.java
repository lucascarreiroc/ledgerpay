package dev.ledgerpay.integration;

import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/** The limits seen from the outside: status codes, headers and the problem body. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "ledgerpay.rate-limit.policies.login.capacity=3",
        "ledgerpay.rate-limit.policies.payments.capacity=3",
        "ledgerpay.rate-limit.policies.api.capacity=8",
})
class RateLimitingIT extends ApiTestSupport {

    @Test
    void paymentsOverTheBudgetGet429WithRetryAfterAndAProblemBody() throws Exception {
        String alice = registerAndLogin();
        String account = openAccount(alice, "BRL");
        for (int i = 0; i < 3; i++) {
            deposit(alice, account, "1.00");
        }

        depositRequest(alice, account)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "20"))
                .andExpect(header().string("X-RateLimit-Limit", "3"))
                .andExpect(header().string("X-RateLimit-Remaining", "0"))
                .andExpect(jsonPath("$.code").value("rate-limit-exceeded"))
                .andExpect(jsonPath("$.retryAfterSeconds").value(20))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.instance").value(endsWith("/deposits")));

        // Reading is a separate budget: a user stopped from moving money can still check the balance.
        mvc.perform(get("/api/accounts/{id}", account).header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk());
    }

    @Test
    void budgetsBelongToTheUserNotToTheWholeApi() throws Exception {
        String alice = registerAndLogin();
        String bob = registerAndLogin();
        String aliceAccount = openAccount(alice, "BRL");
        String bobAccount = openAccount(bob, "BRL");
        for (int i = 0; i < 3; i++) {
            deposit(alice, aliceAccount, "1.00");
        }
        depositRequest(alice, aliceAccount).andExpect(status().isTooManyRequests());

        deposit(bob, bobAccount, "1.00");
    }

    @Test
    void successfulResponsesReportTheRemainingBudget() throws Exception {
        String alice = registerAndLogin();

        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk())
                .andExpect(header().string("X-RateLimit-Limit", "8"))
                .andExpect(header().string("X-RateLimit-Remaining", "7"));
    }

    @Test
    void generalApiBudgetAlsoApplies() throws Exception {
        String alice = registerAndLogin();
        for (int i = 0; i < 8; i++) {
            mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + alice)).andExpect(status().isOk());
        }

        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + alice))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("rate-limit-exceeded"));
    }

    @Test
    void repeatedLoginAttemptsAreBlockedEvenWithTheRightPassword() throws Exception {
        String email = "guess-" + UUID.randomUUID() + "@test.dev";
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-password\"}".formatted(email)))
                .andExpect(status().isCreated());
        for (int i = 0; i < 3; i++) {
            loginRequest(email, "wrong-guess-" + i).andExpect(status().isUnauthorized());
        }

        // Same e-mail in another case is the same account, and so the same budget.
        loginRequest(email.toUpperCase(), "s3cret-password")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("rate-limit-exceeded"));
    }

    @Test
    void anonymousRequestsAreRejectedByAuthenticationNotCountedAgainstAnyone() throws Exception {
        for (int i = 0; i < 10; i++) {
            mvc.perform(get("/api/accounts")).andExpect(status().isUnauthorized())
                    .andExpect(header().doesNotExist("X-RateLimit-Limit"));
        }
    }

    private ResultActions depositRequest(String token, String account) throws Exception {
        return mvc.perform(post("/api/accounts/{id}/deposits", account).header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":1.00,\"currency\":\"BRL\"}"));
    }

    private ResultActions loginRequest(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)));
    }
}
