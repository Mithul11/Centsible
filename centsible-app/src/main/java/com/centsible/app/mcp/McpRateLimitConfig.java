package com.centsible.app.mcp;

import com.centsible.app.security.ratelimit.RateLimitProperties;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.mcp.McpCallLimiter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Backs the optional MCP server's per-user tool-call limit with the app's Redis rate limiter. The limiter fails
 * closed: an exhausted bucket or an unreachable Redis rejects the call.
 */
@Configuration
@ConditionalOnProperty(prefix = "centsible.mcp", name = "enabled", havingValue = "true")
public class McpRateLimitConfig {

    @Bean
    public McpCallLimiter mcpCallLimiter(RateLimiter rateLimiter) {
        return (key, capacity, period) -> rateLimiter.consume(key, new RateLimitProperties.Rule(capacity, period));
    }
}
