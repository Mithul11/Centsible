package com.centsible.app.security.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

/** Token buckets stored in Redis, shared by every application instance. */
public class RedisRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);
    private static final String KEY_PREFIX = "centsible:rl:";

    private final ProxyManager<String> buckets;

    public RedisRateLimiter(ProxyManager<String> buckets) {
        this.buckets = buckets;
    }

    @Override
    public void consume(String key, RateLimitProperties.Rule rule) {
        ConsumptionProbe probe;
        try {
            probe = buckets.getProxy(KEY_PREFIX + key, () -> configurationFor(rule))
                    .tryConsumeAndReturnRemaining(1);
        } catch (RuntimeException e) {
            // Key is deliberately not logged: it contains a client IP or an email hash.
            log.error("Rate limiter store unavailable; rejecting request", e);
            throw new RateLimiterUnavailableException(e);
        }
        if (!probe.isConsumed()) {
            throw new RateLimitExceededException(Duration.ofNanos(probe.getNanosToWaitForRefill()));
        }
    }

    private static BucketConfiguration configurationFor(RateLimitProperties.Rule rule) {
        return BucketConfiguration.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(rule.capacity())
                        .refillGreedy(rule.capacity(), rule.period())
                        .build())
                .build();
    }
}
