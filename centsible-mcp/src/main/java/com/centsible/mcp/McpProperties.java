package com.centsible.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Settings of the optional MCP server. {@code rateLimit} caps MCP tool calls per user: {@code capacity} calls per
 * {@code period} (default 60 per minute).
 */
@ConfigurationProperties("centsible.mcp")
public record McpProperties(boolean enabled, RateLimit rateLimit) {

    public McpProperties {
        rateLimit = rateLimit == null ? new RateLimit(0, null) : rateLimit;
    }

    public record RateLimit(long capacity, Duration period) {
        public RateLimit {
            capacity = capacity <= 0 ? 60 : capacity;
            period = period == null || period.isZero() || period.isNegative() ? Duration.ofMinutes(1) : period;
        }
    }
}
