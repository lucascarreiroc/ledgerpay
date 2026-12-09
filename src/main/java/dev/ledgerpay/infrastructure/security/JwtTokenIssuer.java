package dev.ledgerpay.infrastructure.security;

import dev.ledgerpay.application.TokenIssuer;
import dev.ledgerpay.domain.User;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

@Component
public class JwtTokenIssuer implements TokenIssuer {

    private final JwtEncoder encoder;
    private final JwtProperties props;
    private final SigningKeyService keys;
    private final Clock clock;

    public JwtTokenIssuer(JwtEncoder encoder, JwtProperties props, SigningKeyService keys, Clock clock) {
        this.encoder = encoder;
        this.props = props;
        this.keys = keys;
        this.clock = clock;
    }

    @Override
    public IssuedToken issue(User user) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(props.issuer())
                .subject(user.getId().toString())
                .issuedAt(now)
                .expiresAt(now.plus(props.ttl()))
                .claim("email", user.getEmail())
                .claim("roles", List.of(user.getRole().name()))
                .build();
        // The kid tells verifiers which published key to use, which is what makes rotation possible.
        var header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keys.signingKeyId()).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(token, props.ttl().toSeconds());
    }
}
