package com.centsible.app.security.ratelimit;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/** Limits for the unauthenticated auth endpoints. Each rule allows {@code capacity} requests per {@code period}. */
@Validated
@ConfigurationProperties("centsible.rate-limit")
public record RateLimitProperties(
        @Valid @NotNull Rule loginPerIp,
        @Valid @NotNull Rule loginPerEmail,
        @Valid @NotNull Rule signupPerIp,
        @Valid @NotNull Rule refreshPerIp) {

    public record Rule(@Positive long capacity, @NotNull Duration period) {
    }
}
