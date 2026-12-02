package dev.ledgerpay.infrastructure.kafka;

import dev.ledgerpay.infrastructure.outbox.EventPublisher;
import dev.ledgerpay.infrastructure.outbox.OutboxEvent;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Publishes outbox events to Kafka. The send is awaited so that the outbox row is only marked as
 * published after the broker acknowledged the record (acks=all, idempotent producer).
 */
public class KafkaEventPublisher implements EventPublisher {

    private final KafkaTemplate<String, String> kafka;

    public KafkaEventPublisher(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public void publish(OutboxEvent event) throws Exception {
        var record = new ProducerRecord<>(KafkaTopics.TRANSFERS, event.getAggregateId().toString(), event.getPayload());
        record.headers()
                .add(KafkaTopics.HEADER_EVENT_ID, event.getId().toString().getBytes(StandardCharsets.UTF_8))
                .add(KafkaTopics.HEADER_EVENT_TYPE, event.getEventType().getBytes(StandardCharsets.UTF_8));
        kafka.send(record).get(10, TimeUnit.SECONDS);
    }
}
