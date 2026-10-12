package com.centsible.app.security.ratelimit;

import com.centsible.app.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

import java.time.Duration;

public class RateLimitExceededException extends ApiException {

    private final Duration retryAfter;

    public RateLimitExceededException(Duration retryAfter) {
        super(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Try again later.");
        this.retryAfter = retryAfter;
    }

    /** Whole seconds to wait, rounded up and at least 1, for the {@code Retry-After} header. */
    public long retryAfterSeconds() {
        long seconds = retryAfter.toSeconds();
        boolean hasRemainder = retryAfter.minusSeconds(seconds).isPositive();
        return Math.max(1, hasRemainder ? seconds + 1 : seconds);
    }

    public ProblemDetail toProblemDetail() {
        return ProblemDetail.forStatusAndDetail(status(), getMessage());
    }
}
