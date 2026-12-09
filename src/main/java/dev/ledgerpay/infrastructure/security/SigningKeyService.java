package dev.ledgerpay.infrastructure.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import jakarta.annotation.PostConstruct;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps the RSA keys that sign access tokens, shared by every instance through the database.
 *
 * <p>Lifecycle of a key:
 * <ol>
 *   <li><b>Created</b> at the start of each rotation period. Its kid is derived from the period, so when
 *       several instances rotate at once they all try to insert the same row and only one succeeds.</li>
 *   <li><b>Published</b> immediately: it appears in the JWKS and every instance accepts it.</li>
 *   <li><b>Signing</b> only after {@code publish-delay}. Since that is longer than the reload interval,
 *       no instance ever receives a token signed by a key it has not loaded yet.</li>
 *   <li><b>Retired</b> once its successor has been signing for longer than the token lifetime: no valid
 *       token can still carry its kid, so it is deleted.</li>
 * </ol>
 */
@Component
public class SigningKeyService {

    private static final Logger log = LoggerFactory.getLogger(SigningKeyService.class);
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(1);

    private final SigningKeyRepository repository;
    private final KeyEncryptor encryptor;
    private final JwtProperties props;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final Map<String, RSAKey> decrypted = new ConcurrentHashMap<>();
    private volatile KeyRing ring = new KeyRing(List.of(), null);

    /** Keys with private parts (never leaves this class) and the public view served as the JWKS. */
    private record KeyRing(List<JWK> keys, String signingKid) {
        JWKSet privateSet() {
            return new JWKSet(keys);
        }

        JWKSet publicSet() {
            return new JWKSet(keys).toPublicJWKSet();
        }
    }

    public SigningKeyService(SigningKeyRepository repository, KeyEncryptor encryptor, JwtProperties props,
                             Clock clock, PlatformTransactionManager txManager) {
        this.repository = repository;
        this.encryptor = encryptor;
        this.props = props;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    @PostConstruct
    void init() {
        maintain();
    }

    /** Runs on every instance; each step is safe to run concurrently with other instances. */
    @Scheduled(fixedDelayString = "${ledgerpay.jwt.refresh-interval:PT1M}",
            initialDelayString = "${ledgerpay.jwt.refresh-interval:PT1M}")
    public void maintain() {
        rotateIfDue();
        purgeRetired();
        reload();
    }

    public String signingKeyId() {
        return ring.signingKid();
    }

    /** For the encoder: private keys, selected by the kid the issuer puts in the header. */
    public JWKSource<SecurityContext> signingKeys() {
        return (selector, context) -> selector.select(ring.privateSet());
    }

    /** For the decoder: public keys of every published key. */
    public JWKSource<SecurityContext> verificationKeys() {
        return (selector, context) -> selector.select(ring.publicSet());
    }

    public Map<String, Object> publicJwks() {
        return ring.publicSet().toJSONObject();
    }

    String kidFor(Instant instant) {
        long period = instant.toEpochMilli() / props.rotationInterval().toMillis();
        return Instant.ofEpochMilli(period * props.rotationInterval().toMillis()).toString();
    }

    void rotateIfDue() {
        Instant now = clock.instant();
        String kid = kidFor(now);
        if (repository.existsById(kid)) {
            return;
        }
        KeyPair pair = generate();
        SigningKey key = new SigningKey(kid,
                Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                encryptor.encrypt(pair.getPrivate().getEncoded()), now);
        try {
            tx.executeWithoutResult(status -> repository.saveAndFlush(key));
            log.info("Created signing key {}; it starts signing after {}", kid, props.publishDelay());
        } catch (DataIntegrityViolationException e) {
            log.debug("Signing key {} was created by another instance", kid);
        }
    }

    void purgeRetired() {
        Instant now = clock.instant();
        List<SigningKey> keys = repository.findAllByOrderByCreatedAtAsc();
        for (int i = 0; i < keys.size() - 1; i++) {
            // Key i stopped signing when its successor started; its last tokens expire ttl later.
            Instant lastTokenExpires = keys.get(i + 1).getCreatedAt().plus(props.publishDelay()).plus(props.ttl());
            if (now.isAfter(lastTokenExpires.plus(CLOCK_SKEW))) {
                SigningKey retired = keys.get(i);
                tx.executeWithoutResult(status -> repository.deleteById(retired.getKid()));
                log.info("Retired signing key {}", retired.getKid());
            }
        }
    }

    void reload() {
        Instant now = clock.instant();
        List<SigningKey> stored = repository.findAllByOrderByCreatedAtAsc();
        Set<String> present = stored.stream().map(SigningKey::getKid).collect(Collectors.toSet());
        decrypted.keySet().retainAll(present);

        List<JWK> keys = new ArrayList<>();
        String signing = null;
        for (SigningKey key : stored) {
            keys.add(decrypted.computeIfAbsent(key.getKid(), kid -> toJwk(key)));
            if (!key.getCreatedAt().plus(props.publishDelay()).isAfter(now)) {
                signing = key.getKid(); // newest key that has been published long enough
            }
        }
        if (signing == null && !stored.isEmpty()) {
            // First start: there is only a brand-new key and nobody could have cached an older one.
            signing = stored.getLast().getKid();
        }
        ring = new KeyRing(List.copyOf(keys), signing);
    }

    private RSAKey toJwk(SigningKey key) {
        try {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            var publicKey = (RSAPublicKey) factory.generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(key.getPublicKey())));
            var privateKey = (RSAPrivateKey) factory.generatePrivate(
                    new PKCS8EncodedKeySpec(encryptor.decrypt(key.getPrivateKeyEncrypted())));
            return new RSAKey.Builder(publicKey)
                    .privateKey(privateKey)
                    .keyID(key.getKid())
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .issueTime(Date.from(key.getCreatedAt()))
                    .build();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Invalid signing key " + key.getKid(), e);
        }
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
