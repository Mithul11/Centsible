package com.centsible.app.security.ratelimit;

import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.data.redis.RedisConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Bucket4j over a dedicated Lettuce client. Connection details come from Spring Boot
 * ({@code spring.data.redis.*}, or a Testcontainers service connection in tests). This is the default store;
 * {@code centsible.rate-limit.store=memory} switches to {@link InMemoryRateLimitConfig} for local development.
 */
@Configuration
@ConditionalOnProperty(prefix = "centsible.rate-limit", name = "store", havingValue = "redis", matchIfMissing = true)
public class RateLimitConfig {

    /** Buckets are removed from Redis once they would have refilled completely, plus this margin. */
    private static final Duration EXPIRY_MARGIN = Duration.ofSeconds(10);

    @Bean(destroyMethod = "shutdown")
    public RedisClient rateLimitRedisClient(RedisConnectionDetails connectionDetails) {
        RedisConnectionDetails.Standalone standalone = connectionDetails.getStandalone();
        RedisURI.Builder uri = RedisURI.builder()
                .withHost(standalone.getHost())
                .withPort(standalone.getPort())
                .withDatabase(standalone.getDatabase());
        String password = connectionDetails.getPassword();
        if (password != null) {
            String username = connectionDetails.getUsername();
            uri = username != null ? uri.withAuthentication(username, password) : uri.withPassword(password.toCharArray());
        }
        return RedisClient.create(uri.build());
    }

    @Bean
    public RateLimiter rateLimiter(RedisClient rateLimitRedisClient) {
        ProxyManager<String> buckets = Bucket4jLettuce.casBasedBuilder(rateLimitRedisClient)
                .expirationAfterWrite(ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(EXPIRY_MARGIN))
                .build()
                .withMapper((String key) -> key.getBytes(StandardCharsets.UTF_8));
        return new RedisRateLimiter(buckets);
    }
}
