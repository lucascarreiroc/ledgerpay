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
import dev.ledgerpay.persistence.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock UserRepository users;
    @Mock PasswordEncoder encoder;
    @Mock TokenIssuer tokenIssuer;
    @Mock RateLimiter rateLimiter;

    AuthService service;

    @BeforeEach
    void setUp() {
        when(encoder.encode("timing-attack-mitigation")).thenReturn("dummy-hash");
        service = new AuthService(users, encoder, tokenIssuer, rateLimiter);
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
    void issuesTokenForValidCredentials() {
        User user = new User("alice@example.com", "hashed", Role.USER);
        var token = new TokenIssuer.IssuedToken("jwt", 1800);
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(encoder.matches("password123", "hashed")).thenReturn(true);
        when(tokenIssuer.issue(user)).thenReturn(token);

        assertThat(service.login("alice@example.com", "password123")).isEqualTo(token);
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
