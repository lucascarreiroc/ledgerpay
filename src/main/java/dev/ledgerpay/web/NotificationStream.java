package dev.ledgerpay.web;

import dev.ledgerpay.application.NotificationsCreated;
import dev.ledgerpay.domain.Notification;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Keeps the open Server-Sent Events connections of each user and pushes new notifications to them.
 *
 * <p>Connections live in memory, so a notification reaches users connected to the same instance that
 * consumed the Kafka event. Running several instances would need a broadcast step (e.g. Redis pub/sub
 * or one Kafka consumer group per instance).
 */
@Component
public class NotificationStream {

    private static final Logger log = LoggerFactory.getLogger(NotificationStream.class);

    /** Clients reconnect after this; keeps dead connections from piling up. */
    static final Duration CONNECTION_TIMEOUT = Duration.ofMinutes(30);

    private final Map<UUID, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public NotificationStream(MeterRegistry meters) {
        Gauge.builder("ledgerpay.sse.connections", this, NotificationStream::connectionCount)
                .description("Open Server-Sent Events connections")
                .register(meters);
    }

    public SseEmitter subscribe(UUID userId) {
        SseEmitter emitter = new SseEmitter(CONNECTION_TIMEOUT.toMillis());
        emitters.computeIfAbsent(userId, id -> new CopyOnWriteArraySet<>()).add(emitter);
        emitter.onCompletion(() -> remove(userId, emitter));
        emitter.onTimeout(() -> remove(userId, emitter));
        emitter.onError(e -> remove(userId, emitter));
        // First event confirms the connection to the client right away
        send(userId, emitter, SseEmitter.event().name("connected").data("ok"));
        return emitter;
    }

    /** Runs only after the notifications were committed, so clients never see rolled back data. */
    @TransactionalEventListener
    public void onNotificationsCreated(NotificationsCreated event) {
        for (Notification notification : event.notifications()) {
            Set<SseEmitter> userEmitters = emitters.getOrDefault(notification.getUserId(), Set.of());
            for (SseEmitter emitter : userEmitters) {
                send(notification.getUserId(), emitter, SseEmitter.event()
                        .id(notification.getId().toString())
                        .name("notification")
                        .data(NotificationController.NotificationResponse.from(notification),
                                MediaType.APPLICATION_JSON));
            }
        }
    }

    /** Proxies and load balancers close idle connections; a comment line every 15s keeps them open. */
    @Scheduled(fixedRate = 15_000)
    public void heartbeat() {
        emitters.forEach((userId, set) -> set.forEach(emitter ->
                send(userId, emitter, SseEmitter.event().comment("keep-alive"))));
    }

    int connectionCount() {
        return emitters.values().stream().mapToInt(Set::size).sum();
    }

    private void send(UUID userId, SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException e) {
            // Client went away: forget the connection instead of failing the caller
            log.debug("Dropping SSE connection of user {}: {}", userId, e.getMessage());
            remove(userId, emitter);
        }
    }

    private void remove(UUID userId, SseEmitter emitter) {
        emitters.computeIfPresent(userId, (id, set) -> {
            set.remove(emitter);
            return set.isEmpty() ? null : set;
        });
    }
}
