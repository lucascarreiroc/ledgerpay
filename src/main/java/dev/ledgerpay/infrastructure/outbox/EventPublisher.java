package dev.ledgerpay.infrastructure.outbox;

/**
 * Destination of outbox events (Kafka, RabbitMQ, SNS, webhook...). Implementations must be idempotent
 * from the consumer's point of view: delivery is at-least-once, so consumers deduplicate by event id.
 */
public interface EventPublisher {

    void publish(OutboxEvent event) throws Exception;
}
