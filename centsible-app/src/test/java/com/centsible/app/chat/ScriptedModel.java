package com.centsible.app.chat;

import org.springframework.ai.chat.messages.AssistantMessage;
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

/** Fake model for the chat web tests: scripted responses in order; records prompts. */
final class ScriptedModel implements ChatModel {

    final List<Prompt> prompts = Collections.synchronizedList(new ArrayList<>());
    private final Deque<ChatResponse> script = new ArrayDeque<>();

    ScriptedModel reply(String text) {
        script.add(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
        return this;
    }

    ScriptedModel toolCall(String tool) {
        AssistantMessage message = AssistantMessage.builder().content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-" + script.size(), "function", tool, "{}")))
                .build();
        script.add(new ChatResponse(List.of(new Generation(message))));
        return this;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        prompts.add(prompt);
        ChatResponse next = script.poll();
        if (next == null) {
            throw new IllegalStateException("No scripted response left");
        }
        return next;
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return ToolCallingChatOptions.builder().build();
    }
}
