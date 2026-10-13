package com.centsible.agents.context;

import com.centsible.core.auth.Scope;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Who an agent acts for and what it may do, built fresh for every chat request.
 *
 * <p>{@code userId} comes from the authenticated principal, never from the model. {@code scopes} is
 * the minimal set for the chosen agent (e.g. the deals agent gets {@code deals:search} and
 * {@code budget:read} only).
 */
public record AgentContext(UUID userId, String agentName, Set<Scope> scopes) {

    /** Key under which the context is exposed in the Spring AI {@code ToolContext}. */
    public static final String TOOL_CONTEXT_KEY = "centsible.agentContext";

    public AgentContext {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(agentName, "agentName");
        if (agentName.isBlank()) {
            throw new IllegalArgumentException("agentName must not be blank");
        }
        scopes = scopes == null || scopes.isEmpty()
                ? Set.of()
                : Set.copyOf(EnumSet.copyOf(scopes));
    }

    public boolean hasAll(Set<Scope> required) {
        return scopes.containsAll(required);
    }
}
