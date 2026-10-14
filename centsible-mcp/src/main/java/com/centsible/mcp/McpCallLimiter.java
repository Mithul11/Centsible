package com.centsible.mcp;

import java.time.Duration;

/**
 * Consumes one MCP tool call from the bucket {@code key}. Implemented by centsible-app over its Redis rate limiter.
 * Any exception (limit reached or store unavailable) rejects the call: the limiter fails closed.
 */
@FunctionalInterface
public interface McpCallLimiter {

    void acquire(String key, long capacity, Duration period);
}
