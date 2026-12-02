package dev.ledgerpay.infrastructure.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Polls the outbox table and forwards pending events to the {@link EventPublisher}.
 * Events that keep failing stop being retried after {@code max-attempts} and stay visible for manual inspection.
 */
@Component
@ConditionalOnProperty(prefix = "ledgerpay.outbox", name = "relay-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository outbox;
    private final EventPublisher publisher;
    private final int batchSize;
    private final int maxAttempts;

    public OutboxRelay(OutboxRepository outbox, EventPublisher publisher, MeterRegistry meters,
                       @Value("${ledgerpay.outbox.batch-size:100}") int batchSize,
                       @Value("${ledgerpay.outbox.max-attempts:10}") int maxAttempts) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        Gauge.builder("ledgerpay.outbox.pending", outbox, OutboxRepository::countByPublishedAtIsNull)
                .description("Events waiting to be published")
                .register(meters);
    }

    @Scheduled(fixedDelayString = "${ledgerpay.outbox.poll-interval:PT1S}")
    @Transactional
    public int relay() {
        List<OutboxEvent> batch = outbox.lockPendingBatch(maxAttempts, Limit.of(batchSize));
        int published = 0;
        for (OutboxEvent event : batch) {
            try {
                publisher.publish(event);
                event.markPublished();
                published++;
            } catch (Exception e) {
                event.markFailed(e);
                log.warn("Failed to publish outbox event {} (attempt {}): {}", event.getId(), event.getAttempts(),
                        e.getMessage());
            }
        }
        return published;
    }
}
