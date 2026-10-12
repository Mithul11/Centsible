package com.centsible.app.security.ratelimit;

import com.centsible.app.security.ProblemDetailWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;

/**
 * Per-client-IP limits on the unauthenticated auth endpoints. The per-email login limit is applied in
 * {@code AuthService}, where the email is known.
 *
 * <p>Uses {@link HttpServletRequest#getRemoteAddr()}. Behind a reverse proxy, set
 * {@code server.forward-headers-strategy} so this is the real client address, and never trust a raw
 * {@code X-Forwarded-For} header.
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private final RateLimiter rateLimiter;
    private final ProblemDetailWriter problemWriter;
    private final Map<String, NamedRule> rulesByPath;

    public AuthRateLimitFilter(RateLimiter rateLimiter, RateLimitProperties limits, ProblemDetailWriter problemWriter) {
        this.rateLimiter = rateLimiter;
        this.problemWriter = problemWriter;
        this.rulesByPath = Map.of(
                "/api/auth/login", new NamedRule("login", limits.loginPerIp()),
                "/api/auth/signup", new NamedRule("signup", limits.signupPerIp()),
                "/api/auth/refresh", new NamedRule("refresh", limits.refreshPerIp()));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !HttpMethod.POST.matches(request.getMethod()) || !rulesByPath.containsKey(path(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        NamedRule rule = rulesByPath.get(path(request));
        try {
            rateLimiter.consume(rule.name() + ":ip:" + request.getRemoteAddr(), rule.rule());
        } catch (RateLimitExceededException e) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()));
            problemWriter.write(request, response, e.toProblemDetail());
            return;
        } catch (RateLimiterUnavailableException e) {
            problemWriter.write(request, response, e.toProblemDetail());
            return;
        }
        chain.doFilter(request, response);
    }

    private static String path(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }

    private record NamedRule(String name, RateLimitProperties.Rule rule) {
    }
}
