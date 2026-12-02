package dev.ledgerpay.domain;

/**
 * CUSTOMER accounts can never go negative. SYSTEM accounts (e.g. the cash/settlement account)
 * represent the outside world and act as the counterparty of deposits, so they may go negative.
 */
public enum AccountType { CUSTOMER, SYSTEM }
