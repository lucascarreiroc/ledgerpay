package dev.ledgerpay.infrastructure.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Default publisher that writes events to the log, so the app runs without a broker. */
@Configuration
@ConditionalOnProperty(prefix = "ledgerpay.events", name = "publisher", havingValue = "log", matchIfMissing = true)
class LoggingEventPublisherConfig {

    @Bean
    EventPublisher loggingEventPublisher() {
        Logger log = LoggerFactory.getLogger("ledgerpay.events");
        return event -> log.info("Publishing {} {} for {} {}: {}", event.getEventType(), event.getId(),
                event.getAggregateType(), event.getAggregateId(), event.getPayload());
    }
}
