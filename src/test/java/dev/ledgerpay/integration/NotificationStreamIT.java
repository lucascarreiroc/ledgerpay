package dev.ledgerpay.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.ledgerpay.application.NotificationService;
import dev.ledgerpay.domain.TransferCompletedEvent;
import dev.ledgerpay.domain.TransferKind;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NotificationStreamIT extends ApiTestSupport {

    @Autowired
    NotificationService notifications;

    @Test
    void pushesNewNotificationsToTheConnectedUser() throws Exception {
        String token = registerAndLogin();
        String account = openAccount(token, "BRL");

        MvcResult stream = mvc.perform(get("/api/notifications/stream")
                        .header("Authorization", "Bearer " + token)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
        assertThat(stream.getResponse().getContentAsString()).contains("event:connected");

        // Same call the Kafka listener makes when a TransferCompletedEvent arrives
        notifications.onTransferCompleted(UUID.randomUUID(), new TransferCompletedEvent(UUID.randomUUID(),
                TransferKind.DEPOSIT, UUID.fromString("00000000-0000-0000-0000-000000000001"),
                UUID.fromString(account), 12_345, "BRL", Instant.now()));

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            String body = stream.getResponse().getContentAsString();
            assertThat(body).contains("event:notification");
            assertThat(body).contains("\"type\":\"DEPOSIT_CONFIRMED\"");
            assertThat(body).contains("\"amount\":123.45");
        });
    }

    @Test
    void doesNotLeakNotificationsToOtherUsers() throws Exception {
        String alice = registerAndLogin();
        String bob = registerAndLogin();
        String aliceAccount = openAccount(alice, "BRL");

        MvcResult bobStream = mvc.perform(get("/api/notifications/stream")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(request().asyncStarted())
                .andReturn();

        notifications.onTransferCompleted(UUID.randomUUID(), new TransferCompletedEvent(UUID.randomUUID(),
                TransferKind.DEPOSIT, UUID.fromString("00000000-0000-0000-0000-000000000001"),
                UUID.fromString(aliceAccount), 500, "BRL", Instant.now()));

        Thread.sleep(500);
        assertThat(bobStream.getResponse().getContentAsString()).doesNotContain("event:notification");
    }

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/notifications/stream")).andExpect(status().isUnauthorized());
    }
}
