package dev.ledgerpay.application;

import dev.ledgerpay.domain.EmailAlreadyRegisteredException;
import dev.ledgerpay.domain.RefreshToken;
import dev.ledgerpay.domain.Role;
import dev.ledgerpay.domain.User;
import dev.ledgerpay.persistence.RefreshTokenRepository;
import dev.ledgerpay.persistence.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final TokenIssuer tokenIssuer;
    private final RateLimiter rateLimiter;
    private final Clock clock;
    private final Duration refreshTtl;
    // Compared against when the email does not exist, so login timing does not reveal registered emails.
    private final String dummyHash;

    public AuthService(UserRepository users, RefreshTokenRepository refreshTokens, PasswordEncoder passwordEncoder,
                       TokenIssuer tokenIssuer, RateLimiter rateLimiter, Clock clock,
                       @Value("${ledgerpay.auth.refresh-ttl:P7D}") Duration refreshTtl) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.passwordEncoder = passwordEncoder;
        this.tokenIssuer = tokenIssuer;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
        this.refreshTtl = refreshTtl;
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

    /** Checks the credentials and starts a new session (a new refresh token family). */
    @Transactional
    public AuthSession login(String email, String rawPassword) {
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
        return startSession(user.get(), UUID.randomUUID());
    }

    /**
     * Exchanges a refresh token for a new access token and a new refresh token (rotation). A token that
     * was already used means two parties hold it, so the whole family is revoked and both must log in
     * again. The revocation must survive the 401, hence {@code noRollbackFor}.
     */
    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public AuthSession refresh(String rawToken) {
        RefreshToken token = refreshTokens.findByTokenHashForUpdate(hash(rawToken))
                .orElseThrow(InvalidRefreshTokenException::new);
        Instant now = clock.instant();
        if (token.getRevokedAt() != null) {
            throw new InvalidRefreshTokenException();
        }
        if (token.getUsedAt() != null) {
            log.warn("Refresh token reuse detected for user {}, revoking family {}", token.getUserId(),
                    token.getFamilyId());
            refreshTokens.revokeFamily(token.getFamilyId(), now);
            throw new InvalidRefreshTokenException();
        }
        if (token.isExpired(now)) {
            throw new InvalidRefreshTokenException();
        }
        token.markUsed(now);
        // Read again on every refresh: a deleted user or a changed role takes effect within one access TTL.
        User user = users.findById(token.getUserId()).orElseThrow(InvalidRefreshTokenException::new);
        return startSession(user, token.getFamilyId());
    }

    /** Ends the session the refresh token belongs to. Unknown tokens are ignored: logout always succeeds. */
    @Transactional
    public void logout(String rawToken) {
        refreshTokens.findByTokenHash(hash(rawToken))
                .ifPresent(token -> refreshTokens.revokeFamily(token.getFamilyId(), clock.instant()));
    }

    /** Expired tokens are useless, and reuse detection only matters while they are still valid. */
    @Scheduled(fixedDelayString = "${ledgerpay.auth.refresh-cleanup-interval:PT1H}", initialDelayString = "PT1M")
    @Transactional
    public void purgeExpiredRefreshTokens() {
        int deleted = refreshTokens.deleteExpiredBefore(clock.instant());
        if (deleted > 0) {
            log.info("Deleted {} expired refresh tokens", deleted);
        }
    }

    private AuthSession startSession(User user, UUID familyId) {
        Instant now = clock.instant();
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        refreshTokens.save(new RefreshToken(user.getId(), familyId, hash(raw), now, now.plus(refreshTtl)));
        TokenIssuer.IssuedToken access = tokenIssuer.issue(user);
        return new AuthSession(access.accessToken(), access.expiresInSeconds(), raw, refreshTtl.toSeconds());
    }

    static String hash(String rawToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
