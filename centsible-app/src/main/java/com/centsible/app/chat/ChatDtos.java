package com.centsible.app.chat;

import com.centsible.agents.chat.ChatHistory;
import com.centsible.agents.chat.ChatTurn;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Chat request and SSE event payloads. */
public final class ChatDtos {

    private ChatDtos() {
    }

    /**
     * One chat message. History is optional, supplied by the client (nothing is stored server-side) and bounded:
     * at most {@value ChatHistory#MAX_TURNS} turns are accepted; the agent sees a further size-bounded, masked copy.
     */
    public record ChatRequest(
            @NotBlank @Size(max = ChatHistory.MAX_MESSAGE_CHARS) String message,
            @Size(max = ChatHistory.MAX_TURNS) List<@Valid @NotNull HistoryTurn> history) {

        List<ChatTurn> turns() {
            return history == null ? List.of() : history.stream().map(HistoryTurn::toTurn).toList();
        }
    }

    public record HistoryTurn(@NotNull ChatTurn.Role role,
                              @NotNull @Size(max = ChatHistory.MAX_MESSAGE_CHARS) String content) {
        ChatTurn toTurn() {
            return new ChatTurn(role, content);
        }
    }

    /** {@code event: status} — a stage of the request, e.g. {@code routing} or {@code verifying}. */
    public record StatusEvent(String stage) {
    }

    /** {@code event: route} — the specialist chosen for this message. */
    public record RouteEvent(String agent, boolean classifiedByModel) {
    }

    /** {@code event: tool} — the agent is calling a tool (name only). */
    public record ToolEvent(String name) {
    }

    /** {@code event: delta} — the next chunk of the verified reply. */
    public record DeltaEvent(String text) {
    }

    /** {@code event: done} — the final status; {@code status} is OK, FAILED_VERIFICATION, BLOCKED, ... */
    public record DoneEvent(String status, String agent, List<String> toolCalls) {
    }

    /** {@code event: error} — the request failed; no partial reply was shown. */
    public record ErrorEvent(String message) {
    }
}
