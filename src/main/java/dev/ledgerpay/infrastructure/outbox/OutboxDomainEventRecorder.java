package dev.ledgerpay.infrastructure.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.ledgerpay.application.DomainEventRecorder;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OutboxDomainEventRecorder implements DomainEventRecorder {

    private final OutboxRepository outbox;
    private final ObjectMapper mapper;

    public OutboxDomainEventRecorder(OutboxRepository outbox, ObjectMapper mapper) {
        this.outbox = outbox;
        this.mapper = mapper;
    }

    /** MANDATORY: recording an event outside the business transaction would break the outbox guarantee. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String aggregateType, UUID aggregateId, Object event) {
        try {
            String payload = mapper.writeValueAsString(event);
            outbox.save(new OutboxEvent(aggregateType, aggregateId, event.getClass().getSimpleName(), payload));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize event " + event, e);
        }
    }
}
