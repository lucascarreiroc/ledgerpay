package dev.ledgerpay.infrastructure.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Default publisher that writes events to the log. Replace with a broker-backed bean in production. */
@Configuration
class LoggingEventPublisherConfig {

    @Bean
    @ConditionalOnMissingBean(EventPublisher.class)
    EventPublisher loggingEventPublisher() {
        Logger log = LoggerFactory.getLogger("ledgerpay.events");
        return event -> log.info("Publishing {} {} for {} {}: {}", event.getEventType(), event.getId(),
                event.getAggregateType(), event.getAggregateId(), event.getPayload());
    }
}
