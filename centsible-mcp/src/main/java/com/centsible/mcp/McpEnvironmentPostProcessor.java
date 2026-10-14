package com.centsible.mcp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ties the Spring AI MCP server starter to {@code centsible.mcp.enabled}. The starter's own auto-configurations
 * default to on, so this forces them off unless Centsible's switch is {@code true}, whatever else is configured.
 *
 * <p>When enabled it also pins the settings the security model relies on: streamable HTTP at {@value #ENDPOINT}
 * (the path the filter chain protects), a sync server, and no automatic publishing of other
 * {@code ToolCallback}/{@code @McpTool} beans. Only {@link McpAutoConfiguration}'s scoped tools are exposed.
 */
public class McpEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    public static final String ENABLED_PROPERTY = "centsible.mcp.enabled";
    public static final String ENDPOINT = "/mcp";
    static final String SOURCE_NAME = "centsibleMcpOverrides";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        boolean enabled = environment.getProperty(ENABLED_PROPERTY, Boolean.class, false);
        Map<String, Object> overrides = new LinkedHashMap<>();
        overrides.put("spring.ai.mcp.server.enabled", Boolean.toString(enabled));
        overrides.put("spring.ai.mcp.server.stdio", "false");
        overrides.put("spring.ai.mcp.server.tool-callback-converter", "false");
        overrides.put("spring.ai.mcp.server.annotation-scanner.enabled", "false");
        overrides.put("spring.ai.mcp.server.protocol", "STREAMABLE");
        overrides.put("spring.ai.mcp.server.type", "SYNC");
        overrides.put("spring.ai.mcp.server.streamable-http.mcp-endpoint", ENDPOINT);
        overrides.put("spring.ai.mcp.server.capabilities.resource", "false");
        overrides.put("spring.ai.mcp.server.capabilities.prompt", "false");
        overrides.put("spring.ai.mcp.server.capabilities.completion", "false");
        environment.getPropertySources().remove(SOURCE_NAME);
        environment.getPropertySources().addFirst(new MapPropertySource(SOURCE_NAME, overrides));
    }

    /** After the config files are loaded, so {@code centsible.mcp.enabled} from application.yml is visible. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
