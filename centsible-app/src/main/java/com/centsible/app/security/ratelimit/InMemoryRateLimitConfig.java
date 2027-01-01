package com.centsible.app.security.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Local-development rate limiting without Redis ({@code centsible.rate-limit.store=memory}). Limits are per
 * process and reset on restart, so never use this with more than one instance or in production.
 */
@Configuration
@ConditionalOnProperty(prefix = "centsible.rate-limit", name = "store", havingValue = "memory")
public class InMemoryRateLimitConfig {

    private static final Logger log = LoggerFactory.getLogger(InMemoryRateLimitConfig.class);

    @Bean
    public RateLimiter rateLimiter() {
        log.warn("Rate limits are kept in memory (centsible.rate-limit.store=memory). Local development only.");
        return new InMemoryRateLimiter();
    }
}
