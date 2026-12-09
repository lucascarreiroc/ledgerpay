package dev.ledgerpay.application;

import dev.ledgerpay.domain.ExchangeRate;
import dev.ledgerpay.persistence.ExchangeRateRepository;
import java.math.BigDecimal;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExchangeRateService {

    private static final Logger log = LoggerFactory.getLogger(ExchangeRateService.class);

    private final ExchangeRateRepository rates;

    public ExchangeRateService(ExchangeRateRepository rates) {
        this.rates = rates;
    }

    @Transactional(readOnly = true)
    public List<ExchangeRate> all() {
        return rates.findAllOrdered();
    }

    /** Creates the pair or changes its rate. Transfers already made keep the rate they were made at. */
    @Transactional
    public ExchangeRate set(String base, String quote, BigDecimal rate) {
        ExchangeRate exchangeRate = rates.find(base, quote)
                .map(existing -> {
                    existing.changeRate(rate);
                    return existing;
                })
                .orElseGet(() -> rates.save(new ExchangeRate(base, quote, rate)));
        log.info("Exchange rate {}->{} set to {}", base, quote, exchangeRate.getRate());
        return exchangeRate;
    }
}
