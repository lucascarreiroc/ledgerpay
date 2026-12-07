package dev.ledgerpay.web;

import dev.ledgerpay.application.NotificationService;
import dev.ledgerpay.domain.Notification;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/notifications")
@Validated
@Tag(name = "Notifications")
@SecurityRequirement(name = "bearer")
public class NotificationController {

    private final NotificationService notifications;
    private final NotificationStream stream;

    public NotificationController(NotificationService notifications, NotificationStream stream) {
        this.notifications = notifications;
        this.stream = stream;
    }

    @GetMapping
    @Operation(summary = "Latest notifications, produced asynchronously from Kafka events")
    public NotificationsResponse list(@AuthenticationPrincipal Jwt jwt,
                                      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        UUID user = CurrentUser.id(jwt);
        return new NotificationsResponse(notifications.unreadCount(user),
                notifications.latest(user, limit).stream().map(NotificationResponse::from).toList());
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Server-Sent Events stream: pushes each new notification as it is created")
    public SseEmitter stream(@AuthenticationPrincipal Jwt jwt) {
        return stream.subscribe(CurrentUser.id(jwt));
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Mark all notifications as read")
    public void readAll(@AuthenticationPrincipal Jwt jwt) {
        notifications.markAllRead(CurrentUser.id(jwt));
    }

    public record NotificationsResponse(long unread, List<NotificationResponse> items) {
    }

    public record NotificationResponse(UUID id, String type, UUID transferId, UUID accountId, UUID counterpartyAccount,
                                       BigDecimal amount, String currency, Instant createdAt, boolean read) {
        static NotificationResponse from(Notification n) {
            return new NotificationResponse(n.getId(), n.getType().name(), n.getTransferId(), n.getAccountId(),
                    n.getCounterpartyAccount(), n.amount().toDecimal(), n.amount().currency(), n.getCreatedAt(),
                    n.getReadAt() != null);
        }
    }
}
