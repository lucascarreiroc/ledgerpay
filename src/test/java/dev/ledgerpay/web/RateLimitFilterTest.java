package dev.ledgerpay.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ledgerpay.application.RateLimitPolicy;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

class RateLimitFilterTest {

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
            "POST, /api/transfers,                     PAYMENTS",
            "POST, /api/transfers/,                    PAYMENTS",
            "POST, /api/accounts/123/deposits,         PAYMENTS",
            "GET,  /api/transfers,                     API",
            "GET,  /api/accounts/123/statement,        API",
            "POST, /api/accounts,                      API",
            "POST, /api/accounts/123/deposits/extra,   API",
            "POST, /api/notifications/read-all,        API",
    })
    void moneyMovingRequestsUseThePaymentsBudget(String method, String path, RateLimitPolicy expected) {
        assertThat(RateLimitFilter.policyFor(new MockHttpServletRequest(method, path))).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"/ledgerpay, /ledgerpay/api/transfers, PAYMENTS", "/ledgerpay, /ledgerpay/api/accounts, API"})
    void ignoresTheContextPath(String contextPath, String uri, RateLimitPolicy expected) {
        var request = new MockHttpServletRequest("POST", uri);
        request.setContextPath(contextPath);

        assertThat(RateLimitFilter.policyFor(request)).isEqualTo(expected);
    }
}
