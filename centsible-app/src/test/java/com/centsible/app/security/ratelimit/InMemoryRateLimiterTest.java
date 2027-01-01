package com.centsible.app.security.ratelimit;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class InMemoryRateLimiterTest {

    private static final RateLimitProperties.Rule THREE_PER_MINUTE =
            new RateLimitProperties.Rule(3, Duration.ofMinutes(1));

    private final InMemoryRateLimiter limiter = new InMemoryRateLimiter();

    @Test
    void allows_capacity_then_rejects_with_retry_after() {
        for (int i = 0; i < 3; i++) {
            assertThatCode(() -> limiter.consume("login:ip:203.0.113.7", THREE_PER_MINUTE)).doesNotThrowAnyException();
        }

        RateLimitExceededException exceeded = catchThrowableOfType(RateLimitExceededException.class,
                () -> limiter.consume("login:ip:203.0.113.7", THREE_PER_MINUTE));

        assertThat(exceeded).isNotNull();
        assertThat(exceeded.retryAfterSeconds()).isBetween(1L, 60L);
    }

    @Test
    void keys_have_separate_buckets() {
        for (int i = 0; i < 3; i++) {
            limiter.consume("login:ip:203.0.113.7", THREE_PER_MINUTE);
        }

        assertThatCode(() -> limiter.consume("login:ip:203.0.113.8", THREE_PER_MINUTE)).doesNotThrowAnyException();
    }
}
