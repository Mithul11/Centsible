package com.centsible.app.security.ratelimit;

import com.centsible.app.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** The rate-limit store is unreachable. Auth endpoints fail closed rather than run unthrottled. */
public class RateLimiterUnavailableException extends ApiException {

    public RateLimiterUnavailableException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "Service temporarily unavailable. Try again later.");
        initCause(cause);
    }

    public ProblemDetail toProblemDetail() {
        return ProblemDetail.forStatusAndDetail(status(), getMessage());
    }
}
