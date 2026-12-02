package dev.ledgerpay.infrastructure.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.ledgerpay.application.NotificationService;
import dev.ledgerpay.domain.TransferCompletedEvent;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;

/** Consumes transfer events and turns them into user notifications. */
public class TransferEventsListener {

    private static final Logger log = LoggerFactory.getLogger(TransferEventsListener.class);

    private final NotificationService notifications;
    private final ObjectMapper mapper;

    public TransferEventsListener(NotificationService notifications, ObjectMapper mapper) {
        this.notifications = notifications;
        this.mapper = mapper;
    }

    @KafkaListener(topics = KafkaTopics.TRANSFERS, groupId = "ledgerpay-notifications")
    public void onEvent(@Payload String payload,
                        @Header(KafkaTopics.HEADER_EVENT_ID) String eventId,
                        @Header(KafkaTopics.HEADER_EVENT_TYPE) String eventType) throws Exception {
        if (!TransferCompletedEvent.class.getSimpleName().equals(eventType)) {
            log.debug("Ignoring event {} of type {}", eventId, eventType);
            return;
        }
        var event = mapper.readValue(payload, TransferCompletedEvent.class);
        int created = notifications.onTransferCompleted(UUID.fromString(eventId), event);
        log.debug("Event {} produced {} notification(s)", eventId, created);
    }
}
