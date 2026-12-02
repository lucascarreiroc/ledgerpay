package dev.ledgerpay.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.ledgerpay.infrastructure.kafka.KafkaTopics;
import dev.ledgerpay.persistence.NotificationRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.ActiveProfiles;

/**
 * Full asynchronous pipeline against an in-memory Kafka broker:
 * HTTP transfer -> outbox row -> relay -> Kafka topic -> listener -> notifications.
 */
@SpringBootTest(properties = {
        "ledgerpay.events.publisher=kafka",
        "ledgerpay.outbox.relay-enabled=true",
        "ledgerpay.outbox.poll-interval=PT0.2S",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(partitions = 3, topics = {KafkaTopics.TRANSFERS, KafkaTopics.TRANSFERS_DLT})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class KafkaEventsIT extends ApiTestSupport {

    @Autowired
    NotificationRepository notifications;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Test
    void transferProducesNotificationsForBothPartiesThroughKafka() throws Exception {
        String alice = registerAndLogin();
        String bob = registerAndLogin();
        String aliceAccount = openAccount(alice, "BRL");
        String bobAccount = openAccount(bob, "BRL");
        deposit(alice, aliceAccount, "80.00");

        transfer(alice, UUID.randomUUID().toString(), aliceAccount, bobAccount, "25.00")
                .andExpect(status().isCreated());

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            var bobFeed = getJson(bob, "/api/notifications");
            assertThat(bobFeed.get("unread").asInt()).isEqualTo(1);
            assertThat(bobFeed.get("items").get(0).get("type").asText()).isEqualTo("TRANSFER_RECEIVED");
            assertThat(bobFeed.get("items").get(0).get("amount").decimalValue()).isEqualByComparingTo("25.00");

            var aliceFeed = getJson(alice, "/api/notifications");
            assertThat(aliceFeed.get("items")).extracting(n -> n.get("type").asText())
                    .containsExactlyInAnyOrder("DEPOSIT_CONFIRMED", "TRANSFER_SENT");
        });

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/notifications/read-all")
                .header("Authorization", "Bearer " + bob)).andExpect(status().isNoContent());
        assertThat(getJson(bob, "/api/notifications").get("unread").asInt()).isZero();
    }

    @Test
    void duplicatedDeliveryOfTheSameEventIsProcessedOnce() throws Exception {
        String alice = registerAndLogin();
        String aliceAccount = openAccount(alice, "BRL");
        deposit(alice, aliceAccount, "10.00");
        await().atMost(Duration.ofSeconds(20))
                .until(() -> getJson(alice, "/api/notifications").get("items").size() == 1);
        var original = notifications.findAll().stream()
                .filter(n -> n.getAccountId().toString().equals(aliceAccount))
                .findFirst().orElseThrow();
        long before = notifications.count();

        // Simulate the broker redelivering the same event (e.g. consumer crashed before committing the offset)
        String payload = """
                {"transferId":"%s","kind":"DEPOSIT","sourceAccountId":"00000000-0000-0000-0000-000000000001",
                 "destinationAccountId":"%s","amountMinor":1000,"currency":"BRL","occurredAt":"2026-01-01T00:00:00Z"}
                """.formatted(original.getTransferId(), aliceAccount);
        for (int i = 0; i < 3; i++) {
            var record = new ProducerRecord<>(KafkaTopics.TRANSFERS, original.getTransferId().toString(), payload);
            record.headers().add(KafkaTopics.HEADER_EVENT_ID,
                    original.getEventId().toString().getBytes(StandardCharsets.UTF_8));
            record.headers().add(KafkaTopics.HEADER_EVENT_TYPE,
                    "TransferCompletedEvent".getBytes(StandardCharsets.UTF_8));
            kafka.send(record).get();
        }

        // Give the listener time to consume the duplicates, then confirm nothing new was created
        Thread.sleep(2_000);
        assertThat(notifications.count()).isEqualTo(before);
    }
}
