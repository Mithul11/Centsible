package com.centsible.agents.chat;

import com.centsible.agents.AgentKind;
import com.centsible.agents.guardrail.GuardedReply;

import java.util.List;

/**
 * The result of one chat message.
 *
 * @param status    OK, FAILED_VERIFICATION or BLOCKED from the guardrails, or NOT_PERMITTED / UNAVAILABLE when no
 *                  agent was called
 * @param agent     the specialist that answered; null when none was called
 * @param text      the reply, safe to show: masked and never an unverified number
 * @param toolCalls names of the tools the agent called, in order
 */
public record ChatOutcome(Status status, AgentKind agent, String text, List<String> toolCalls) {

    public enum Status { OK, FAILED_VERIFICATION, BLOCKED, NOT_PERMITTED, UNAVAILABLE }

    public ChatOutcome {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    static ChatOutcome of(AgentKind agent, GuardedReply reply, List<String> toolCalls) {
        Status status = switch (reply.status()) {
            case OK -> Status.OK;
            case FAILED_VERIFICATION -> Status.FAILED_VERIFICATION;
            case BLOCKED -> Status.BLOCKED;
        };
        return new ChatOutcome(status, agent, reply.text(), toolCalls);
    }

    static ChatOutcome refused(Status status, AgentKind agent, String text) {
        return new ChatOutcome(status, agent, text, List.of());
    }
}
