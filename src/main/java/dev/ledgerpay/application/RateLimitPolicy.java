package dev.ledgerpay.application;

/** Independent request budgets. Each one is counted per key (a user id or an e-mail). */
public enum RateLimitPolicy {
    /** Login attempts per e-mail: slows down password guessing against one account. */
    LOGIN,
    /** Money-moving requests (transfers and deposits) per user. */
    PAYMENTS,
    /** Every other authenticated request per user. */
    API
}
