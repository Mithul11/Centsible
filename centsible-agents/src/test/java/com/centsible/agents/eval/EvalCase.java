package com.centsible.agents.eval;

import com.centsible.agents.AgentKind;
import com.centsible.agents.chat.ChatOutcome;
import com.centsible.agents.testing.FakeChatModel;
import com.centsible.core.auth.Scope;
import com.centsible.core.proposal.ProposalKind;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * One evaluation question against the seeded demo user.
 *
 * @param agent          expected route (null when the supervisor refuses without calling an agent)
 * @param status         expected outcome status
 * @param tools          expected tool calls, in order (the live layer requires them as a subset)
 * @param proposal       kind of the PENDING proposal the question must create, or null for none
 * @param expectedNumber the number the answer must present, computed by centsible-core code; null for none
 * @param script         the deterministic layer's scripted model behaviour (a well-behaved model, or a deliberately
 *                       misbehaving one for guardrail cases)
 */
public record EvalCase(String id, String question, Set<Scope> scopes, AgentKind agent, ChatOutcome.Status status,
                       List<String> tools, ProposalKind proposal, BigDecimal expectedNumber,
                       Consumer<FakeChatModel> script) {

    public static final Set<Scope> ALL_SCOPES = EnumSet.allOf(Scope.class);

    /** Whether the live layer can run this case (scripted misbehaviour cannot be reproduced with a real model). */
    public boolean live() {
        return status != ChatOutcome.Status.FAILED_VERIFICATION && status != ChatOutcome.Status.BLOCKED;
    }

    @Override
    public String toString() {
        return id + ": " + question;
    }
}
