package com.centsible.mcp;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Entry point for the optional MCP server. Nothing in this module is loaded unless
 * {@code centsible.mcp.enabled=true}. MCP tool registration is added in build step 7.
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "centsible.mcp", name = "enabled", havingValue = "true")
public class McpAutoConfiguration {
}
