package com.centsible.agents.chat;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.util.List;
import java.util.Objects;

/**
 * Delegating tool callback that reports each call (tool name only, never arguments) to the request's
 * {@link ChatListener} and records the name in the request's call trace. It adds no access: the delegate
 * still checks scopes and audits.
 */
final class ObservedToolCallback implements ToolCallback {

    private final ToolCallback delegate;
    private final ChatListener listener;
    private final List<String> trace;

    ObservedToolCallback(ToolCallback delegate, ChatListener listener, List<String> trace) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.listener = Objects.requireNonNull(listener, "listener");
        this.trace = Objects.requireNonNull(trace, "trace");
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
        return call(toolInput, null);
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        String name = getToolDefinition().name();
        synchronized (trace) {
            trace.add(name);
        }
        listener.onToolCall(name);
        return delegate.call(toolInput, toolContext);
    }
}
