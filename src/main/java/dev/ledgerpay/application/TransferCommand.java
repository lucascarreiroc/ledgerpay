package dev.ledgerpay.application;

import dev.ledgerpay.domain.Money;
import dev.ledgerpay.domain.TransferKind;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * Request to move money. For deposits {@code sourceAccountId} is null and resolved to the
 * system settlement account of the currency.
 */
public record TransferCommand(
        UUID requestedBy,
        TransferKind kind,
        UUID sourceAccountId,
        UUID destinationAccountId,
        Money amount,
        String description,
        String idempotencyKey) {

    public TransferCommand {
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(destinationAccountId, "destinationAccountId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }

    /** SHA-256 of the semantic payload, used to detect reuse of an Idempotency-Key with a different body. */
    public String fingerprint() {
        String canonical = String.join("|", kind.name(), String.valueOf(sourceAccountId),
                destinationAccountId.toString(), Long.toString(amount.amountMinor()), amount.currency(),
                Objects.toString(description, ""));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
