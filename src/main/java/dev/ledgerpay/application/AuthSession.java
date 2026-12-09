package dev.ledgerpay.application;

/** What a login or a refresh hands back: a short-lived access token and the refresh token that renews it. */
public record AuthSession(String accessToken, long expiresInSeconds, String refreshToken,
                          long refreshExpiresInSeconds) {
}
