package dev.ledgerpay.application;

/**
 * Port used by application services to record domain events. The implementation must persist the
 * event in the same database transaction as the business change (transactional outbox pattern), so
 * events are never lost and never published for rolled-back operations.
 */
public interface DomainEventRecorder {

    void record(String aggregateType, java.util.UUID aggregateId, Object event);
}
