package com.centsible.app.chat;

import com.centsible.agents.AgentKind;
import com.centsible.agents.chat.ChatListener;
import com.centsible.agents.chat.ChatOutcome;
import com.centsible.agents.chat.ChatTurn;
import com.centsible.agents.chat.Supervisor;
import com.centsible.app.chat.ChatDtos.DeltaEvent;
import com.centsible.app.chat.ChatDtos.DoneEvent;
import com.centsible.app.chat.ChatDtos.ErrorEvent;
import com.centsible.app.chat.ChatDtos.RouteEvent;
import com.centsible.app.chat.ChatDtos.StatusEvent;
import com.centsible.app.chat.ChatDtos.ToolEvent;
import com.centsible.core.auth.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Streams a chat reply as Server-Sent Events without weakening the guardrails.
 *
 * <p>The output guardrail must see the whole reply to re-scan it for PII and to verify every amount against the
 * tool results, so the model is never streamed token by token. Instead the guarded call runs to completion on a
 * virtual thread while the stream reports progress ({@code status}, {@code route}, {@code tool} events: names only,
 * never data). Only then is the verified, masked reply sent as {@code delta} chunks, followed by {@code done}.
 * Unverified text therefore never reaches the client, not even partially.
 */
@Service
public class ChatStreamService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ChatStreamService.class);

    private final ChatProperties properties;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ChatStreamService(ChatProperties properties) {
        this.properties = properties;
    }

    public SseEmitter start(Supervisor supervisor, UUID userId, Set<Scope> scopes, String message,
                            List<ChatTurn> history) {
        SseEmitter emitter = new SseEmitter(properties.timeout().toMillis());
        executor.execute(() -> run(emitter, supervisor, userId, scopes, message, history));
        return emitter;
    }

    private void run(SseEmitter emitter, Supervisor supervisor, UUID userId, Set<Scope> scopes, String message,
                     List<ChatTurn> history) {
        try {
            send(emitter, "status", new StatusEvent("routing"));
            ChatOutcome outcome = supervisor.handle(userId, scopes, message, history, new ChatListener() {
                @Override
                public void onRoute(AgentKind agent, boolean classifiedByModel) {
                    send(emitter, "route", new RouteEvent(agent.agentName(), classifiedByModel));
                }

                @Override
                public void onToolCall(String toolName) {
                    send(emitter, "tool", new ToolEvent(toolName));
                }
            });
            if (outcome.agent() != null && outcome.status() != ChatOutcome.Status.NOT_PERMITTED) {
                send(emitter, "status", new StatusEvent("verified"));
            }
            for (String chunk : chunks(outcome.text(), properties.chunkChars())) {
                send(emitter, "delta", new DeltaEvent(chunk));
            }
            send(emitter, "done", new DoneEvent(outcome.status().name(),
                    outcome.agent() == null ? null : outcome.agent().agentName(), outcome.toolCalls()));
            emitter.complete();
        } catch (RuntimeException e) {
            // Class name only: messages could echo user text.
            log.warn("Chat request failed: {}", e.getClass().getSimpleName());
            try {
                send(emitter, "error", new ErrorEvent("The assistant couldn't answer right now. Please try again."));
            } catch (RuntimeException ignored) {
                // the client is gone
            }
            emitter.complete();
        }
    }

    private static void send(SseEmitter emitter, String name, Object data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            throw new ClientGoneException(e);
        }
    }

    /** Splits text at spaces into chunks of about {@code size} characters; joining them gives the text back. */
    static List<String> chunks(String text, int size) {
        List<String> out = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + size);
            if (end < text.length()) {
                int space = text.lastIndexOf(' ', end - 1);
                if (space > start) {
                    end = space + 1;
                }
            }
            out.add(text.substring(start, end));
            start = end;
        }
        return out;
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }

    private static final class ClientGoneException extends RuntimeException {
        ClientGoneException(Throwable cause) {
            super(cause);
        }
    }
}
