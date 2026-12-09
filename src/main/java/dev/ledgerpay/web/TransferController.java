package dev.ledgerpay.web;

import dev.ledgerpay.application.TransferCommand;
import dev.ledgerpay.application.TransferResult;
import dev.ledgerpay.application.TransferService;
import dev.ledgerpay.domain.Money;
import dev.ledgerpay.domain.TransferKind;
import dev.ledgerpay.web.dto.TransferDtos.TransferRequest;
import dev.ledgerpay.web.dto.TransferDtos.TransferResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/transfers")
@Validated
@Tag(name = "Transfers")
@SecurityRequirement(name = "bearer")
public class TransferController {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final TransferService transferService;

    public TransferController(TransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping
    @Operation(summary = "Transfer money from one of my accounts to any account",
            description = "The amount is in the source account's currency. If the destination account is in "
                    + "another currency, the amount is converted at the current rate (see /api/exchange-rates). "
                    + "Safe to retry: repeating a request with the same Idempotency-Key returns the original "
                    + "transfer with header Idempotent-Replayed: true. Reusing a key with a different body returns 409.")
    public ResponseEntity<TransferResponse> transfer(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "Client-generated unique key, e.g. a UUID")
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @Valid @RequestBody TransferRequest request) {
        var command = new TransferCommand(CurrentUser.id(jwt), TransferKind.TRANSFER, request.sourceAccountId(),
                request.destinationAccountId(), Money.of(request.amount(), request.currency()),
                request.description(), key, request.expectedExchangeRate());
        return toResponse(transferService.execute(command));
    }

    static ResponseEntity<TransferResponse> toResponse(TransferResult result) {
        var body = TransferResponse.from(result.transfer());
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .location(URI.create("/api/transfers/" + body.id()))
                .header(REPLAYED_HEADER, String.valueOf(result.replayed()))
                .body(body);
    }
}
