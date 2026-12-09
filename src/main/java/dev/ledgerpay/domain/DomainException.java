package dev.ledgerpay.domain;

/**
 * Base type for business rule violations. Each subtype maps to a specific HTTP problem type.
 */
public abstract sealed class DomainException extends RuntimeException
        permits AccountNotFoundException, CurrencyMismatchException, InsufficientFundsException,
        InvalidAmountException, InvalidTransferException, IdempotencyConflictException,
        AccessDeniedToAccountException, EmailAlreadyRegisteredException, ExchangeRateUnavailableException,
        ExchangeRateChangedException {

    protected DomainException(String message) {
        super(message);
    }

    /** Stable, machine-readable error code exposed to API clients. */
    public abstract String code();
}
