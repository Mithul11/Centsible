package com.centsible.agents.testing;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.function.Function;

/**
 * Scripted fake model for agent tests and the deterministic eval layer. Each step answers one model call, either
 * with text or with tool calls; text and tool arguments may be computed from the prompt the model received (for
 * example to quote a number from a tool result, the way a well-behaved model would). Records every prompt.
 */
public final class FakeChatModel implements ChatModel {

    /** One tool call the fake model asks for; {@code args} is JSON computed from the current prompt. */
    public record Invocation(String tool, Function<Prompt, String> args) {
        public static Invocation of(String tool, String json) {
            return new Invocation(tool, p -> json);
        }
    }

    private final Deque<Function<Prompt, ChatResponse>> script = new ArrayDeque<>();
    private final List<Prompt> prompts = Collections.synchronizedList(new ArrayList<>());
    private int nextId;

    public FakeChatModel reply(String text) {
        return reply(p -> text);
    }

    public FakeChatModel reply(Function<Prompt, String> text) {
        script.add(p -> new ChatResponse(List.of(new Generation(new AssistantMessage(text.apply(p))))));
        return this;
    }

    public FakeChatModel toolCalls(Invocation... invocations) {
        script.add(p -> {
            List<AssistantMessage.ToolCall> calls = new ArrayList<>();
            for (Invocation inv : invocations) {
                calls.add(new AssistantMessage.ToolCall("call-" + (++nextId), "function", inv.tool(), inv.args().apply(p)));
            }
            AssistantMessage message = AssistantMessage.builder().content("").toolCalls(calls).build();
            return new ChatResponse(List.of(new Generation(message)));
        });
        return this;
    }

    public FakeChatModel toolCall(String tool, String json) {
        return toolCalls(Invocation.of(tool, json));
    }

    public List<Prompt> prompts() {
        return prompts;
    }

    public int remainingSteps() {
        return script.size();
    }

    /** The newest result of {@code tool} in the prompt, as the model saw it (masked). */
    public static String toolResult(Prompt prompt, String tool) {
        List<Message> messages = prompt.getInstructions();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof ToolResponseMessage t) {
                for (ToolResponseMessage.ToolResponse r : t.getResponses()) {
                    if (r.name().equals(tool)) {
                        return r.responseData();
                    }
                }
            }
        }
        throw new AssertionError("no result of " + tool + " in prompt");
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        prompts.add(prompt);
        Function<Prompt, ChatResponse> next = script.poll();
        if (next == null) {
            throw new IllegalStateException("No scripted response left");
        }
        return next.apply(prompt);
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return ToolCallingChatOptions.builder().build();
    }
}
