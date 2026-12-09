package dev.ledgerpay.persistence;

import dev.ledgerpay.domain.Notification;
import dev.ledgerpay.domain.NotificationType;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    boolean existsByEventIdAndUserIdAndType(UUID eventId, UUID userId, NotificationType type);

    List<Notification> findByUserIdOrderByCreatedAtDesc(UUID userId, Limit limit);

    List<Notification> findByUserIdAndReadAtIsNull(UUID userId);

    long countByUserIdAndReadAtIsNull(UUID userId);
}
