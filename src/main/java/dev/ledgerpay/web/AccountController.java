package dev.ledgerpay.web;

import dev.ledgerpay.application.AccountService;
import dev.ledgerpay.application.TransferCommand;
import dev.ledgerpay.application.TransferService;
import dev.ledgerpay.domain.Money;
import dev.ledgerpay.domain.TransferKind;
import dev.ledgerpay.web.dto.AccountDtos.*;
import dev.ledgerpay.web.dto.PageResponse;
import dev.ledgerpay.web.dto.TransferDtos.DepositRequest;
import dev.ledgerpay.web.dto.TransferDtos.TransferResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/accounts")
@Validated
@Tag(name = "Accounts")
@SecurityRequirement(name = "bearer")
public class AccountController {

    private final AccountService accountService;
    private final TransferService transferService;

    public AccountController(AccountService accountService, TransferService transferService) {
        this.accountService = accountService;
        this.transferService = transferService;
    }

    @PostMapping
    @Operation(summary = "Open a new account in the given currency")
    public ResponseEntity<AccountResponse> open(@AuthenticationPrincipal Jwt jwt,
                                                @Valid @RequestBody OpenAccountRequest request) {
        var account = accountService.open(CurrentUser.id(jwt), request.currency());
        return ResponseEntity.created(URI.create("/api/accounts/" + account.getId()))
                .body(AccountResponse.from(account));
    }

    @GetMapping
    @Operation(summary = "List my accounts")
    public List<AccountResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return accountService.listOwnedBy(CurrentUser.id(jwt)).stream().map(AccountResponse::from).toList();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get one of my accounts")
    public AccountResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return AccountResponse.from(accountService.getOwned(CurrentUser.id(jwt), id));
    }

    @GetMapping("/{id}/statement")
    @Operation(summary = "Paginated ledger entries of an account, newest first")
    public PageResponse<EntryResponse> statement(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                                 @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(accountService.statement(CurrentUser.id(jwt), id, page, size), EntryResponse::from);
    }

    @PostMapping("/{id}/deposits")
    @Operation(summary = "Deposit money into one of my accounts (simulated cash-in)")
    public ResponseEntity<TransferResponse> deposit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                    @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
                                                    @Valid @RequestBody DepositRequest request) {
        var command = new TransferCommand(CurrentUser.id(jwt), TransferKind.DEPOSIT, null, id,
                Money.of(request.amount(), request.currency()), "Deposit", key);
        return TransferController.toResponse(transferService.execute(command));
    }
}
