package com.centsible.mcp;

import com.centsible.core.audit.ToolAuditLog;
import com.centsible.core.audit.ToolAuditOutcome;
import com.centsible.tools.ToolCallException;
import com.centsible.tools.context.AgentContext;
import com.centsible.tools.result.ToolResultLedger;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.util.Map;

/**
 * Wraps one {@code FinanceTools} callback for MCP. For every call it:
 * <ol>
 *   <li>reads the {@link McpCaller} put in the MCP transport context by the HTTP request (never tool arguments);</li>
 *   <li>consumes one call from the user's MCP rate limit, failing closed;</li>
 *   <li>runs the tool with an {@link AgentContext} of that user, agent {@value #AGENT_NAME} and the token's scopes,
 *       so FinanceTools applies the same scope check and audit entry as for in-app agents.</li>
 * </ol>
 */
final class ScopedMcpToolCallback implements ToolCallback {

    static final String AGENT_NAME = "mcp";
    static final String RATE_LIMITED = "Too many tool calls; try again in a minute.";
    static final String NOT_AUTHENTICATED = "This MCP call is not authenticated.";

    private static final Logger log = LoggerFactory.getLogger(ScopedMcpToolCallback.class);

    private final ToolCallback delegate;
    private final ToolAuditLog audit;
    private final McpCallLimiter limiter;
    private final McpProperties.RateLimit rateLimit;

    ScopedMcpToolCallback(ToolCallback delegate, ToolAuditLog audit, McpCallLimiter limiter,
                          McpProperties.RateLimit rateLimit) {
        this.delegate = delegate;
        this.audit = audit;
        this.limiter = limiter;
        this.rateLimit = rateLimit;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String toolInput) {
        throw new ToolCallException(ToolAuditOutcome.DENIED, NOT_AUTHENTICATED);
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        McpCaller caller = caller(toolContext);
        if (caller == null) {
            throw new ToolCallException(ToolAuditOutcome.DENIED, NOT_AUTHENTICATED);
        }
        String tool = delegate.getToolDefinition().name();
        try {
            limiter.acquire("mcp:user:" + caller.userId(), rateLimit.capacity(), rateLimit.period());
        } catch (RuntimeException e) {
            log.warn("MCP tool call rejected by the rate limiter: {}", e.getClass().getSimpleName());
            audit.record(new ToolAuditLog.Entry(caller.userId(), AGENT_NAME, tool, ToolAuditOutcome.DENIED,
                    "reason=rate_limited"));
            throw new ToolCallException(ToolAuditOutcome.DENIED, RATE_LIMITED);
        }
        AgentContext agent = new AgentContext(caller.userId(), AGENT_NAME, caller.scopes());
        return delegate.call(toolInput, new ToolContext(Map.of(
                AgentContext.TOOL_CONTEXT_KEY, agent,
                ToolResultLedger.TOOL_CONTEXT_KEY, new ToolResultLedger())));
    }

    private static McpCaller caller(ToolContext toolContext) {
        McpTransportContext transport = McpToolUtils.getMcpExchange(toolContext)
                .map(McpSyncServerExchange::transportContext)
                .orElse(null);
        Object value = transport == null ? null : transport.get(McpCaller.CONTEXT_KEY);
        return value instanceof McpCaller caller ? caller : null;
    }
}
