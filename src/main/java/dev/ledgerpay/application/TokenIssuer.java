package dev.ledgerpay.application;

import dev.ledgerpay.domain.User;

/** Port for issuing access tokens; implemented by the security infrastructure (JWT). */
public interface TokenIssuer {

    IssuedToken issue(User user);

    record IssuedToken(String accessToken, long expiresInSeconds) {
    }
}
