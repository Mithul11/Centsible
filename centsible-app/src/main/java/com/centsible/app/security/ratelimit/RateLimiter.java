package com.centsible.app.security.ratelimit;

/** Consumes one request from the bucket identified by {@code key}. */
public interface RateLimiter {

    /**
     * @throws RateLimitExceededException when the bucket is empty
     * @throws RateLimiterUnavailableException when the backing store cannot be reached (fails closed)
     */
    void consume(String key, RateLimitProperties.Rule rule);
}
