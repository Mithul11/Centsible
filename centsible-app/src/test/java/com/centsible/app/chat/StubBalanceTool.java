package com.centsible.app.chat;

import com.centsible.tools.ToolNames;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;

/** Stand-in for FinanceTools' get_balance in web tests: same name (so ToolScopes applies), fixed result. */
final class StubBalanceTool implements ToolCallback {

    @Override
    public ToolDefinition getToolDefinition() {
        return DefaultToolDefinition.builder().name(ToolNames.GET_BALANCE).description("Balances")
                .inputSchema("{\"type\":\"object\",\"properties\":{}}").build();
    }

    @Override
    public String call(String toolInput) {
        return "{\"accounts\":[],\"netTotalInr\":\"1234.50\"}";
    }
}
