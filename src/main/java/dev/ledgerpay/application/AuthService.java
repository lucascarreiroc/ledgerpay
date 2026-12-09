package dev.ledgerpay.application;

import dev.ledgerpay.domain.EmailAlreadyRegisteredException;
import dev.ledgerpay.domain.Role;
import dev.ledgerpay.domain.User;
import dev.ledgerpay.persistence.UserRepository;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final TokenIssuer tokenIssuer;
    private final RateLimiter rateLimiter;
    // Compared against when the email does not exist, so login timing does not reveal registered emails.
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, TokenIssuer tokenIssuer,
                       RateLimiter rateLimiter) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokenIssuer = tokenIssuer;
        this.rateLimiter = rateLimiter;
        this.dummyHash = passwordEncoder.encode("timing-attack-mitigation");
    }

    @Transactional
    public User register(String email, String rawPassword) {
        return register(email, rawPassword, Role.USER);
    }

    @Transactional
    public User register(String email, String rawPassword, Role role) {
        String normalized = email.toLowerCase();
        if (users.existsByEmail(normalized)) {
            throw new EmailAlreadyRegisteredException(normalized);
        }
        return users.save(new User(normalized, passwordEncoder.encode(rawPassword), role));
    }

    @Transactional(readOnly = true)
    public TokenIssuer.IssuedToken login(String email, String rawPassword) {
        String normalized = email.toLowerCase();
        // Checked before the deliberately slow BCrypt comparison, so rejected guesses cost no server CPU.
        // Keyed by e-mail: spreading the attempts over many IPs does not get around it.
        RateLimitDecision decision = rateLimiter.tryAcquire(RateLimitPolicy.LOGIN, normalized);
        if (!decision.allowed()) {
            throw new RateLimitExceededException(RateLimitPolicy.LOGIN, decision);
        }
        var user = users.findByEmail(normalized);
        String hash = user.map(User::getPasswordHash).orElse(dummyHash);
        boolean matches = passwordEncoder.matches(rawPassword, hash);
        if (user.isEmpty() || !matches) {
            throw new BadCredentialsException("Invalid email or password");
        }
        return tokenIssuer.issue(user.get());
    }
}
