package com.centsible.agents.chat;

import com.centsible.tools.untrusted.UntrustedData;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Bounds the client-supplied conversation history and renders it for the system prompt.
 *
 * <p>History is not stored on the server. Only the last {@link #MAX_TURNS} turns are used, each cut to
 * {@link #MAX_TURN_CHARS} characters and all together to {@link #MAX_TOTAL_CHARS} (newest kept first). It is
 * wrapped as untrusted data because the client sends it, and it goes into the system message, which the input
 * guardrail masks like every other message. Numbers in history are deliberately not added to the amount ledger:
 * a reply may only state amounts from this request's tool results or the current question.
 */
public final class ChatHistory {

    public static final int MAX_MESSAGE_CHARS = 2000;
    public static final int MAX_TURNS = 10;
    public static final int MAX_TURN_CHARS = 1000;
    public static final int MAX_TOTAL_CHARS = 6000;

    private ChatHistory() {
    }

    static String boundMessage(String message) {
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
        String trimmed = message.strip();
        return trimmed.length() > MAX_MESSAGE_CHARS ? trimmed.substring(0, MAX_MESSAGE_CHARS) : trimmed;
    }

    /** The bounded history as a system-prompt section, or an empty string when there is none. */
    public static String render(List<ChatTurn> history) {
        if (history == null || history.isEmpty()) {
            return "";
        }
        Deque<String> lines = new ArrayDeque<>();
        int total = 0;
        int from = Math.max(0, history.size() - MAX_TURNS);
        for (int i = history.size() - 1; i >= from; i--) {
            ChatTurn turn = history.get(i);
            if (turn == null || turn.content().isBlank()) {
                continue;
            }
            String content = turn.content().strip();
            if (content.length() > MAX_TURN_CHARS) {
                content = content.substring(0, MAX_TURN_CHARS);
            }
            String line = (turn.role() == ChatTurn.Role.USER ? "User: " : "Assistant: ") + content;
            if (total + line.length() > MAX_TOTAL_CHARS) {
                break;
            }
            total += line.length();
            lines.addFirst(line);
        }
        if (lines.isEmpty()) {
            return "";
        }
        return "\n\nEarlier conversation (context only):\n" + UntrustedData.wrap("chat-history", String.join("\n", lines));
    }
}
