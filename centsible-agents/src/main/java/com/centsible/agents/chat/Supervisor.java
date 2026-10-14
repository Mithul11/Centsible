package com.centsible.agents.chat;

import com.centsible.agents.AgentKind;
import com.centsible.agents.AgentPrompts;
import com.centsible.agents.AgentScopes;
import com.centsible.agents.guardrail.AgentPrompt;
import com.centsible.agents.guardrail.GuardedChatClient;
import com.centsible.agents.guardrail.GuardedReply;
import com.centsible.agents.routing.IntentRouter;
import com.centsible.agents.routing.IntentRouter.Intent;
import com.centsible.core.auth.Scope;
import com.centsible.tools.ToolNames;
import com.centsible.tools.context.AgentContext;
import org.springframework.ai.tool.ToolCallback;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Routes each chat message to exactly one specialist and runs it through the guarded client.
 *
 * <ol>
 *   <li>Deterministic keyword routing ({@link IntentRouter}); only an ambiguous message is classified by the model
 *       (a guarded call with no tools), restricted to agents the caller can use.</li>
 *   <li>A route the caller's scopes cannot support is refused with a clear message; no model call is made. So is a
 *       deals question when no search provider is configured.</li>
 *   <li>The agent's {@link AgentContext} holds the agent's scopes ∩ the caller's scopes, and it is offered only its
 *       allow-listed tools that those scopes permit.</li>
 * </ol>
 */
public final class Supervisor {

    public static final String SUPERVISOR_NAME = "supervisor";
    public static final String DEALS_NOT_CONFIGURED = "Deals search is not configured on this server, so I can't look"
            + " up offers. I can help with your spending, budgets, loans, plans and transaction categories.";
    public static final String NO_AGENT_ALLOWED = "Your access token doesn't allow the assistant to read or change"
            + " any of your finance data. Use a token with at least one of the scopes txn:read, budget:read,"
            + " loan:read, plan:write or deals:search.";

    private final GuardedChatClient client;
    private final Map<String, ToolCallback> toolsByName;
    private final IntentRouter router = new IntentRouter();
    private final boolean dealsSearchConfigured;

    /** Deals search counts as configured when the {@code web_search_deals} tool is among the callbacks. */
    public Supervisor(GuardedChatClient client, List<ToolCallback> financeTools) {
        this(client, financeTools, financeTools.stream()
                .anyMatch(t -> ToolNames.WEB_SEARCH_DEALS.equals(t.getToolDefinition().name())));
    }

    /** @param dealsSearchConfigured false when {@code CENTSIBLE_SEARCH_PROVIDER=none}: deals questions are refused */
    public Supervisor(GuardedChatClient client, List<ToolCallback> financeTools, boolean dealsSearchConfigured) {
        this.dealsSearchConfigured = dealsSearchConfigured;
        this.client = Objects.requireNonNull(client, "client");
        Map<String, ToolCallback> map = new LinkedHashMap<>();
        for (ToolCallback t : financeTools) {
            map.put(t.getToolDefinition().name(), t);
        }
        this.toolsByName = Map.copyOf(map);
    }

    public ChatOutcome handle(UUID userId, Set<Scope> callerScopes, String message, List<ChatTurn> history,
                              ChatListener listener) {
        Objects.requireNonNull(userId, "userId");
        String text = ChatHistory.boundMessage(message);
        ChatListener events = listener == null ? ChatListener.NONE : listener;

        Intent intent = router.route(text);
        if (intent == Intent.DEALS && !dealsSearchConfigured) {
            return ChatOutcome.refused(ChatOutcome.Status.UNAVAILABLE, AgentKind.DEALS, DEALS_NOT_CONFIGURED);
        }
        AgentKind agent = IntentRouter.agentFor(intent);
        boolean classified = false;
        if (agent == null) {
            List<AgentKind> usable = Arrays.stream(AgentKind.values())
                    .filter(a -> AgentScopes.supports(a, callerScopes))
                    .filter(a -> a != AgentKind.DEALS || dealsSearchConfigured).toList();
            if (usable.isEmpty()) {
                return ChatOutcome.refused(ChatOutcome.Status.NOT_PERMITTED, null, NO_AGENT_ALLOWED);
            }
            agent = classify(userId, text, usable);
            classified = true;
        }
        if (!AgentScopes.supports(agent, callerScopes)) {
            return ChatOutcome.refused(ChatOutcome.Status.NOT_PERMITTED, agent, notPermitted(agent));
        }
        events.onRoute(agent, classified);
        return runAgent(userId, callerScopes, agent, text, history, events);
    }

    /** Runs one specialist directly (used by {@link #handle} and the evaluation suite). */
    public ChatOutcome runAgent(UUID userId, Set<Scope> callerScopes, AgentKind agent, String message,
                                List<ChatTurn> history, ChatListener listener) {
        Set<Scope> scopes = AgentScopes.effectiveScopes(agent, callerScopes);
        AgentContext context = new AgentContext(userId, agent.agentName(), scopes);
        List<String> trace = new ArrayList<>();
        List<ToolCallback> tools = new ArrayList<>();
        for (String name : AgentScopes.allowedTools(agent, scopes)) {
            ToolCallback tool = toolsByName.get(name);
            if (tool != null) {
                tools.add(new ObservedToolCallback(tool, listener == null ? ChatListener.NONE : listener, trace));
            }
        }
        String system = AgentPrompts.systemPrompt(agent) + ChatHistory.render(history);
        GuardedReply reply = client.call(context, new AgentPrompt(system, ChatHistory.boundMessage(message), tools));
        List<String> calls;
        synchronized (trace) {
            calls = List.copyOf(trace);
        }
        return ChatOutcome.of(agent, reply, calls);
    }

    private AgentKind classify(UUID userId, String text, List<AgentKind> usable) {
        if (usable.size() == 1) {
            return usable.get(0);
        }
        List<String> names = usable.stream().map(AgentKind::agentName).toList();
        String system = AgentPrompts.ROUTER + "\nAllowed answers: " + String.join(", ", names) + ".";
        GuardedReply reply = client.call(new AgentContext(userId, SUPERVISOR_NAME, Set.of()),
                AgentPrompt.of(system, text));
        if (reply.isOk()) {
            String answer = reply.text().trim().toLowerCase(Locale.ROOT);
            for (AgentKind agent : usable) {
                if (answer.equals(agent.agentName()) || answer.startsWith(agent.agentName())) {
                    return agent;
                }
            }
        }
        return usable.contains(AgentKind.INSIGHTS) ? AgentKind.INSIGHTS : usable.get(0);
    }

    private static String notPermitted(AgentKind agent) {
        Set<Scope> needed = AgentScopes.scopesOf(agent);
        return "This looks like a question for the " + agent.agentName() + " assistant, but your access token"
                + " doesn't allow it. It works with these scopes: " + Scope.format(needed) + ".";
    }
}
