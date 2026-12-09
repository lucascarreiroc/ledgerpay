package dev.ledgerpay.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.ledgerpay.application.RateLimitDecision;
import dev.ledgerpay.application.RateLimitPolicy;
import dev.ledgerpay.application.RateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.regex.Pattern;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Per-user request budgets. Runs right after the JWT is validated, so the budget belongs to the user
 * (the token's subject), not to an IP address that many users may share behind the same NAT.
 *
 * <p>Money-moving requests have their own, smaller budget: a script hammering transfers is stopped
 * without affecting how that user browses their statement.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Pattern DEPOSIT_PATH = Pattern.compile("^/api/accounts/[^/]+/deposits/?$");

    private final RateLimiter rateLimiter;
    private final ObjectMapper json;

    public RateLimitFilter(RateLimiter rateLimiter, ObjectMapper json) {
        this.rateLimiter = rateLimiter;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token)) {
            chain.doFilter(request, response); // anonymous: public endpoint or about to get a 401
            return;
        }

        RateLimitDecision decision = rateLimiter.tryAcquire(policyFor(request), token.getName());
        RateLimitProblems.headers(decision).forEach((name, values) -> response.setHeader(name, values.getFirst()));
        if (decision.allowed()) {
            chain.doFilter(request, response);
            return;
        }

        ProblemDetail problem = RateLimitProblems.problem(decision);
        problem.setInstance(URI.create(request.getRequestURI()));
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), problem);
    }

    static RateLimitPolicy policyFor(HttpServletRequest request) {
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return RateLimitPolicy.API;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean movesMoney = path.equals("/api/transfers") || path.equals("/api/transfers/")
                || DEPOSIT_PATH.matcher(path).matches();
        return movesMoney ? RateLimitPolicy.PAYMENTS : RateLimitPolicy.API;
    }
}
