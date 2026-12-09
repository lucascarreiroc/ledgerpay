package dev.ledgerpay.application;

/** The refresh token is unknown, expired, revoked or was already used; mapped to HTTP 401. */
public class InvalidRefreshTokenException extends RuntimeException {

    public InvalidRefreshTokenException() {
        super("Refresh token is invalid or expired, please log in again");
    }
}
