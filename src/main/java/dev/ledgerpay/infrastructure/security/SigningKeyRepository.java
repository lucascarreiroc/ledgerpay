package dev.ledgerpay.infrastructure.security;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SigningKeyRepository extends JpaRepository<SigningKey, String> {

    List<SigningKey> findAllByOrderByCreatedAtAsc();

    List<SigningKey> findByCreatedAtBefore(Instant instant);
}
