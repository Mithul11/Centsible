package com.centsible.app.chat;

import com.centsible.agents.chat.Supervisor;

import java.util.Optional;

/**
 * The supervisor when an LLM provider is configured, or nothing when {@code CENTSIBLE_LLM_PROVIDER} is
 * {@code none} (the default). The app always starts; chat requests are answered with 503 until a provider is set.
 */
public final class ChatGateway {

    private final Supervisor supervisor;

    private ChatGateway(Supervisor supervisor) {
        this.supervisor = supervisor;
    }

    public static ChatGateway of(Supervisor supervisor) {
        return new ChatGateway(supervisor);
    }

    public static ChatGateway unavailable() {
        return new ChatGateway(null);
    }

    public Optional<Supervisor> supervisor() {
        return Optional.ofNullable(supervisor);
    }
}
