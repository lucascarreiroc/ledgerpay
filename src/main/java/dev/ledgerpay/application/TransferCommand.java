package dev.ledgerpay.application;

import dev.ledgerpay.domain.Money;
import dev.ledgerpay.domain.TransferKind;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * Request to move money. For deposits {@code sourceAccountId} is null and resolved to the
 * system settlement account of the currency.
 *
 * <p>{@code amount} is always in the source account's currency. When the destination account is in another
 * currency, {@code expectedExchangeRate} (optional) is the rate the user saw and agreed to: if the current
 * rate is different, the transfer is refused instead of converting at a rate nobody confirmed.
 */
public record TransferCommand(
        UUID requestedBy,
        TransferKind kind,
        UUID sourceAccountId,
        UUID destinationAccountId,
        Money amount,
        String description,
        String idempotencyKey,
        BigDecimal expectedExchangeRate) {

    public TransferCommand(UUID requestedBy, TransferKind kind, UUID sourceAccountId, UUID destinationAccountId,
                           Money amount, String description, String idempotencyKey) {
        this(requestedBy, kind, sourceAccountId, destinationAccountId, amount, description, idempotencyKey, null);
    }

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
        if (expectedExchangeRate != null) {
            // Appended only when present, so fingerprints of requests without a rate never change.
            canonical += "|rate=" + expectedExchangeRate.stripTrailingZeros().toPlainString();
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
