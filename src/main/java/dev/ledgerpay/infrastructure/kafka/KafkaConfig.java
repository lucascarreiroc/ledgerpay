package dev.ledgerpay.infrastructure.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.ledgerpay.application.NotificationService;
import dev.ledgerpay.infrastructure.outbox.EventPublisher;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Active only with {@code ledgerpay.events.publisher=kafka}. Without it, events go to the log and
 * the application runs with no broker at all (handy for local development and most tests).
 */
@Configuration
@ConditionalOnProperty(prefix = "ledgerpay.events", name = "publisher", havingValue = "kafka")
public class KafkaConfig {

    @Bean
    NewTopic transfersTopic() {
        return TopicBuilder.name(KafkaTopics.TRANSFERS).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic transfersDeadLetterTopic() {
        return TopicBuilder.name(KafkaTopics.TRANSFERS_DLT).partitions(3).replicas(1).build();
    }

    @Bean
    EventPublisher kafkaEventPublisher(KafkaTemplate<String, String> kafka) {
        return new KafkaEventPublisher(kafka);
    }

    @Bean
    TransferEventsListener transferEventsListener(NotificationService notifications, ObjectMapper mapper) {
        return new TransferEventsListener(notifications, mapper);
    }

    /** Retries with exponential backoff, then sends the record to the dead letter topic instead of blocking the partition. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka) {
        var backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxElapsedTime(10_000);
        var handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka), backOff);
        handler.addNotRetryableExceptions(com.fasterxml.jackson.core.JsonProcessingException.class,
                IllegalArgumentException.class);
        return handler;
    }
}
