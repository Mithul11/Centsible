package com.centsible.agents.chat;

import java.util.Objects;

/** One earlier turn of the conversation, as sent by the client. */
public record ChatTurn(Role role, String content) {

    public enum Role { USER, ASSISTANT }

    public ChatTurn {
        Objects.requireNonNull(role, "role");
        content = content == null ? "" : content;
    }
}
