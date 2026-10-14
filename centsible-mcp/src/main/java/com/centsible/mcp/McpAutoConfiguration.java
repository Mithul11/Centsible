package com.centsible.mcp;

import com.centsible.core.audit.ToolAuditLog;
import com.centsible.tools.DealsTools;
import com.centsible.tools.FinanceTools;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.transport.WebMvcStreamableServerTransportProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.ai.mcp.server.autoconfigure.McpServerStreamableHttpWebMvcAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerObjectMapperAutoConfiguration;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The optional MCP server. Nothing here is loaded unless {@code centsible.mcp.enabled=true}; the Spring AI starter
 * is tied to the same switch by {@link McpEnvironmentPostProcessor}.
 *
 * <p>Exposes every {@link FinanceTools} tool over streamable HTTP at {@code /mcp}. Authentication is done by the
 * application's security filter chain; this module reads the authenticated caller into the MCP transport context
 * and wraps every tool in a {@link ScopedMcpToolCallback}.
 */
@AutoConfiguration(after = McpServerObjectMapperAutoConfiguration.class,
        before = {McpServerStreamableHttpWebMvcAutoConfiguration.class, McpServerAutoConfiguration.class})
@ConditionalOnProperty(prefix = "centsible.mcp", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(McpProperties.class)
public class McpAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(McpAutoConfiguration.class);

    /** Replaces the starter's transport (it backs off) to add the caller extractor; same path and JSON mapper. */
    @Bean
    public WebMvcStreamableServerTransportProvider webMvcStreamableServerTransportProvider(
            @Qualifier("mcpServerObjectMapper") ObjectMapper objectMapper) {
        return WebMvcStreamableServerTransportProvider.builder()
                .jsonMapper(new JacksonMcpJsonMapper(objectMapper))
                .mcpEndpoint(McpEnvironmentPostProcessor.ENDPOINT)
                .contextExtractor(McpCaller.extractor())
                .build();
    }

    /** One MCP tool per FinanceTools and DealsTools method, each scoped, audited and rate limited per user. */
    @Bean
    public List<SyncToolSpecification> centsibleMcpTools(FinanceTools financeTools,
                                                         ObjectProvider<DealsTools> dealsTools,
                                                         ToolAuditLog audit,
                                                         ObjectProvider<McpCallLimiter> limiter,
                                                         McpProperties properties) {
        McpCallLimiter callLimiter = limiter.getIfAvailable(() -> {
            log.warn("No McpCallLimiter configured; every MCP tool call will be rejected");
            return (key, capacity, period) -> {
                throw new IllegalStateException("no MCP rate limiter");
            };
        });
        List<Object> toolObjects = new ArrayList<>(List.of(financeTools));
        dealsTools.ifAvailable(toolObjects::add);
        ToolCallback[] callbacks = MethodToolCallbackProvider.builder().toolObjects(toolObjects.toArray()).build()
                .getToolCallbacks();
        return Arrays.stream(callbacks)
                .<ToolCallback>map(callback -> new ScopedMcpToolCallback(callback, audit, callLimiter,
                        properties.rateLimit()))
                .map(McpToolUtils::toSyncToolSpecification)
                .toList();
    }
}
