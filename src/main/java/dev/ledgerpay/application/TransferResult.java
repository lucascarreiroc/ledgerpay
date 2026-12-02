package dev.ledgerpay.application;

import dev.ledgerpay.domain.Transfer;

/** @param replayed true when the response comes from a previous request with the same Idempotency-Key */
public record TransferResult(Transfer transfer, boolean replayed) {
}
