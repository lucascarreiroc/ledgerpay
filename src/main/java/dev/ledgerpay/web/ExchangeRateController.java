package dev.ledgerpay.web;

import dev.ledgerpay.application.ExchangeRateService;
import dev.ledgerpay.web.dto.TransferDtos.ExchangeRateResponse;
import dev.ledgerpay.web.dto.TransferDtos.ExchangeRateUpdate;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "Exchange rates")
@SecurityRequirement(name = "bearer")
public class ExchangeRateController {

    private final ExchangeRateService rates;

    public ExchangeRateController(ExchangeRateService rates) {
        this.rates = rates;
    }

    @GetMapping("/api/exchange-rates")
    @Operation(summary = "Current rates: one unit of base buys rate units of quote")
    public List<ExchangeRateResponse> list() {
        return rates.all().stream().map(ExchangeRateResponse::from).toList();
    }

    @PutMapping("/api/admin/exchange-rates/{base}/{quote}")
    @Operation(summary = "Create or change a rate (ADMIN)")
    public ExchangeRateResponse set(@PathVariable @Pattern(regexp = "BRL|USD|EUR") String base,
                                    @PathVariable @Pattern(regexp = "BRL|USD|EUR") String quote,
                                    @Valid @RequestBody ExchangeRateUpdate update) {
        return ExchangeRateResponse.from(rates.set(base, quote, update.rate()));
    }
}
