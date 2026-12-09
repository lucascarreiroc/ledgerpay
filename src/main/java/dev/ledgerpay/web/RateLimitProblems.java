package dev.ledgerpay.web;

import dev.ledgerpay.application.RateLimitDecision;
import java.net.URI;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** One place for the 429 response shape, used by both the filter and the exception handler. */
final class RateLimitProblems {

    static final String LIMIT_HEADER = "X-RateLimit-Limit";
    static final String REMAINING_HEADER = "X-RateLimit-Remaining";

    private RateLimitProblems() {
    }

    static ProblemDetail problem(RateLimitDecision decision) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                "Too many requests, retry in " + decision.retryAfterSeconds() + " seconds");
        pd.setType(URI.create("https://ledgerpay.dev/problems/rate-limit-exceeded"));
        pd.setTitle(HttpStatus.TOO_MANY_REQUESTS.getReasonPhrase());
        pd.setProperty("code", "rate-limit-exceeded");
        pd.setProperty("retryAfterSeconds", decision.retryAfterSeconds());
        return pd;
    }

    static HttpHeaders headers(RateLimitDecision decision) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(LIMIT_HEADER, Long.toString(decision.limit()));
        headers.set(REMAINING_HEADER, Long.toString(decision.remaining()));
        if (!decision.allowed()) {
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(decision.retryAfterSeconds()));
        }
        return headers;
    }
}
