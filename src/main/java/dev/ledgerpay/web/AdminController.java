package dev.ledgerpay.web;

import dev.ledgerpay.application.LedgerIntegrityService;
import dev.ledgerpay.application.LedgerIntegrityService.IntegrityReport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
@Tag(name = "Administration")
@SecurityRequirement(name = "bearer")
public class AdminController {

    private final LedgerIntegrityService integrityService;

    public AdminController(LedgerIntegrityService integrityService) {
        this.integrityService = integrityService;
    }

    @GetMapping("/ledger/integrity")
    @Operation(summary = "Verify double-entry invariants across the whole ledger")
    public IntegrityReport integrity() {
        return integrityService.check();
    }
}
