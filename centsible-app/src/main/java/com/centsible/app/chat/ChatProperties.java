package com.centsible.app.chat;

import com.centsible.app.security.ratelimit.RateLimitProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Chat endpoint settings.
 *
 * @param rateLimit     messages per user (Bucket4j in Redis, fails closed)
 * @param timeout       how long one request may run before the stream is closed with an error event
 * @param chunkChars    approximate size of each streamed text chunk of the verified reply
 */
@Validated
@ConfigurationProperties("centsible.chat")
public record ChatProperties(@Valid @NotNull RateLimitProperties.Rule rateLimit,
                             @NotNull Duration timeout,
                             @Positive int chunkChars) {
}
