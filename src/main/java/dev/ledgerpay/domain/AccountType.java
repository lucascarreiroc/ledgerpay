package dev.ledgerpay.domain;

/**
 * CUSTOMER accounts can never go negative. The other types belong to the bank and may go negative:
 * <ul>
 *   <li>SYSTEM: the outside world (cash/settlement), counterparty of deposits.</li>
 *   <li>FX: the bank's position in each currency, counterparty of currency conversions. A BRL to USD
 *       transfer credits FX-BRL and debits FX-USD, so every currency's ledger still balances on its own.</li>
 * </ul>
 */
public enum AccountType { CUSTOMER, SYSTEM, FX }
