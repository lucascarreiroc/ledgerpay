package dev.ledgerpay.application;

import dev.ledgerpay.domain.Notification;
import java.util.List;

/**
 * Published when new notifications were saved. Listeners that push them to clients must run only
 * after the transaction commits, otherwise a client could see a notification that was rolled back.
 */
public record NotificationsCreated(List<Notification> notifications) {
}
