package dev.ledgerpay.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RefreshTokenIT extends ApiTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void refreshRotatesTokensAndTheNewAccessTokenWorks() throws Exception {
        JsonNode login = loginSession();
        String refresh = login.get("refreshToken").asText();
        assertThat(login.get("refreshExpiresIn").asLong()).isEqualTo(7 * 24 * 3600);

        JsonNode renewed = json.readTree(refresh(refresh).andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn().getResponse().getContentAsString());

        assertThat(renewed.get("refreshToken").asText()).isNotEqualTo(refresh);
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + renewed.get("accessToken").asText()))
                .andExpect(status().isOk());
        // Only hashes are stored.
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where token_hash = ?", Integer.class,
                refresh)).isZero();
    }

    @Test
    void reusingARefreshTokenRevokesEveryTokenOfTheSession() throws Exception {
        String stolen = loginSession().get("refreshToken").asText();
        String legitimate = json.readTree(refresh(stolen).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("refreshToken").asText();

        refresh(stolen).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid-refresh-token"));
        // The family was revoked, so the token handed out by the legitimate refresh no longer works either.
        refresh(legitimate).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRevokesTheSession() throws Exception {
        String refresh = loginSession().get("refreshToken").asText();

        logout(refresh).andExpect(status().isNoContent());
        logout(refresh).andExpect(status().isNoContent());
        logout("never-issued").andExpect(status().isNoContent());

        refresh(refresh).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsUnknownAndMalformedRefreshTokens() throws Exception {
        refresh("never-issued").andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void concurrentRefreshesWithTheSameTokenLetOnlyOneThrough() throws Exception {
        String refresh = loginSession().get("refreshToken").asText();
        int threads = 8;
        var start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                Callable<Integer> call = () -> {
                    start.await();
                    return refresh(refresh).andReturn().getResponse().getStatus();
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (var result : results) {
                statuses.add(result.get());
            }
            assertThat(statuses).containsOnly(200, 401);
            assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        }
    }

    private JsonNode loginSession() throws Exception {
        String email = "refresh-" + UUID.randomUUID() + "@test.dev";
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-password\"}".formatted(email)))
                .andExpect(status().isCreated());
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-password\"}".formatted(email)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private ResultActions refresh(String token) throws Exception {
        return mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"%s\"}".formatted(token)));
    }

    private ResultActions logout(String token) throws Exception {
        return mvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"%s\"}".formatted(token)));
    }
}
