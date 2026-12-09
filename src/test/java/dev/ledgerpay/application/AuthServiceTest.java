package dev.ledgerpay.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.ledgerpay.domain.EmailAlreadyRegisteredException;
import dev.ledgerpay.domain.Role;
import dev.ledgerpay.domain.User;
import dev.ledgerpay.domain.RefreshToken;
import dev.ledgerpay.persistence.RefreshTokenRepository;
import dev.ledgerpay.persistence.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    static final Instant NOW = Instant.parse("2026-01-10T12:00:00Z");

    @Mock UserRepository users;
    @Mock RefreshTokenRepository refreshTokens;
    @Mock PasswordEncoder encoder;
    @Mock TokenIssuer tokenIssuer;
    @Mock RateLimiter rateLimiter;

    AuthService service;

    @BeforeEach
    void setUp() {
        when(encoder.encode("timing-attack-mitigation")).thenReturn("dummy-hash");
        service = new AuthService(users, refreshTokens, encoder, tokenIssuer, rateLimiter,
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofDays(7));
        lenient().when(rateLimiter.tryAcquire(eq(RateLimitPolicy.LOGIN), anyString()))
                .thenReturn(RateLimitDecision.allowed(5, 4));
    }

    @Test
    void registersUserWithNormalizedEmailAndHashedPassword() {
        when(encoder.encode("password123")).thenReturn("hashed");
        when(users.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User user = service.register("Alice@Example.COM", "password123");

        assertThat(user.getEmail()).isEqualTo("alice@example.com");
        assertThat(user.getPasswordHash()).isEqualTo("hashed");
        assertThat(user.getRole()).isEqualTo(Role.USER);
    }

    @Test
    void rejectsDuplicateEmail() {
        when(users.existsByEmail("alice@example.com")).thenReturn(true);

        assertThatThrownBy(() -> service.register("alice@example.com", "password123"))
                .isInstanceOf(EmailAlreadyRegisteredException.class);
        verify(users, never()).save(any());
    }

    @Test
    void issuesAccessAndRefreshTokenForValidCredentials() {
        User user = new User("alice@example.com", "hashed", Role.USER);
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(encoder.matches("password123", "hashed")).thenReturn(true);
        when(tokenIssuer.issue(user)).thenReturn(new TokenIssuer.IssuedToken("jwt", 900));

        AuthSession session = service.login("alice@example.com", "password123");

        assertThat(session.accessToken()).isEqualTo("jwt");
        assertThat(session.expiresInSeconds()).isEqualTo(900);
        assertThat(session.refreshExpiresInSeconds()).isEqualTo(Duration.ofDays(7).toSeconds());
        var stored = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokens).save(stored.capture());
        // Only the hash is stored, never the token itself.
        assertThat(stored.getValue().getTokenHash()).isEqualTo(AuthService.hash(session.refreshToken()))
                .isNotEqualTo(session.refreshToken()).hasSize(64);
        assertThat(stored.getValue().getUserId()).isEqualTo(user.getId());
        assertThat(stored.getValue().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
    }

    @Test
    void refreshRotatesTheTokenWithinTheSameFamily() {
        User user = new User("alice@example.com", "hashed", Role.USER);
        UUID family = UUID.randomUUID();
        var current = new RefreshToken(user.getId(), family, AuthService.hash("old"), NOW.minusSeconds(60),
                NOW.plus(Duration.ofDays(1)));
        when(refreshTokens.findByTokenHashForUpdate(AuthService.hash("old"))).thenReturn(Optional.of(current));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(tokenIssuer.issue(user)).thenReturn(new TokenIssuer.IssuedToken("jwt-2", 900));

        AuthSession session = service.refresh("old");

        assertThat(session.accessToken()).isEqualTo("jwt-2");
        assertThat(session.refreshToken()).isNotEqualTo("old");
        assertThat(current.getUsedAt()).isEqualTo(NOW);
        var stored = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokens).save(stored.capture());
        assertThat(stored.getValue().getFamilyId()).isEqualTo(family);
    }

    @Test
    void reusingAUsedRefreshTokenRevokesTheWholeFamily() {
        UUID family = UUID.randomUUID();
        var used = new RefreshToken(UUID.randomUUID(), family, AuthService.hash("stolen"), NOW.minusSeconds(60),
                NOW.plus(Duration.ofDays(1)));
        used.markUsed(NOW.minusSeconds(30));
        when(refreshTokens.findByTokenHashForUpdate(AuthService.hash("stolen"))).thenReturn(Optional.of(used));

        assertThatThrownBy(() -> service.refresh("stolen")).isInstanceOf(InvalidRefreshTokenException.class);
        verify(refreshTokens).revokeFamily(family, NOW);
        verify(tokenIssuer, never()).issue(any());
    }

    @Test
    void expiredUnknownOrRevokedRefreshTokensAreRejected() {
        var expired = new RefreshToken(UUID.randomUUID(), UUID.randomUUID(), AuthService.hash("expired"),
                NOW.minus(Duration.ofDays(8)), NOW);
        when(refreshTokens.findByTokenHashForUpdate(AuthService.hash("expired"))).thenReturn(Optional.of(expired));
        when(refreshTokens.findByTokenHashForUpdate(AuthService.hash("unknown"))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("expired")).isInstanceOf(InvalidRefreshTokenException.class);
        assertThatThrownBy(() -> service.refresh("unknown")).isInstanceOf(InvalidRefreshTokenException.class);
        verify(refreshTokens, never()).revokeFamily(any(), any());
        verify(tokenIssuer, never()).issue(any());
    }

    @Test
    void logoutRevokesTheFamilyAndIgnoresUnknownTokens() {
        UUID family = UUID.randomUUID();
        var token = new RefreshToken(UUID.randomUUID(), family, AuthService.hash("mine"), NOW, NOW.plusSeconds(60));
        when(refreshTokens.findByTokenHash(AuthService.hash("mine"))).thenReturn(Optional.of(token));
        when(refreshTokens.findByTokenHash(AuthService.hash("other"))).thenReturn(Optional.empty());

        service.logout("mine");
        service.logout("other");

        verify(refreshTokens).revokeFamily(family, NOW);
    }

    @Test
    void purgeDeletesExpiredRefreshTokens() {
        when(refreshTokens.deleteExpiredBefore(NOW)).thenReturn(3);

        service.purgeExpiredRefreshTokens();

        verify(refreshTokens).deleteExpiredBefore(NOW);
    }

    @Test
    void rejectsWrongPassword() {
        when(users.findByEmail("alice@example.com"))
                .thenReturn(Optional.of(new User("alice@example.com", "hashed", Role.USER)));
        when(encoder.matches("wrong", "hashed")).thenReturn(false);

        assertThatThrownBy(() -> service.login("alice@example.com", "wrong"))
                .isInstanceOf(BadCredentialsException.class);
        verify(tokenIssuer, never()).issue(any());
    }

    @Test
    void unknownEmailStillComparesAHashSoTimingDoesNotRevealRegisteredUsers() {
        when(users.findByEmail(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login("ghost@example.com", "whatever"))
                .isInstanceOf(BadCredentialsException.class);
        verify(encoder).matches(eq("whatever"), eq("dummy-hash"));
    }

    @Test
    void loginOverTheLimitIsRejectedBeforeAnyPasswordCheck() {
        when(rateLimiter.tryAcquire(RateLimitPolicy.LOGIN, "alice@example.com"))
                .thenReturn(RateLimitDecision.rejected(5, 42));

        assertThatThrownBy(() -> service.login("Alice@Example.com", "password123"))
                .isInstanceOf(RateLimitExceededException.class)
                .satisfies(e -> assertThat(((RateLimitExceededException) e).decision().retryAfterSeconds())
                        .isEqualTo(42));
        verify(users, never()).findByEmail(anyString());
        verify(encoder, never()).matches(anyString(), anyString());
    }
}
