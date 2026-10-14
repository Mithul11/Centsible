package com.centsible.agents;

/** The specialist agents the supervisor can route a chat message to. */
public enum AgentKind {
    CATEGORIZER("categorizer"),
    INSIGHTS("insights"),
    PLANNER("planner"),
    DEALS("deals");

    private final String agentName;

    AgentKind(String agentName) {
        this.agentName = agentName;
    }

    /** Lower-case name used in {@code AgentContext}, audit entries and the chat API. */
    public String agentName() {
        return agentName;
    }
}
