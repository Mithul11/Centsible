package com.centsible.agents.guardrail.advisor;

import org.springframework.core.Ordered;

/**
 * Advisor order. Lower runs first on the way in and last on the way out.
 *
 * <pre>
 * OUTPUT_GUARDRAIL (outermost)  sees the final reply only: PII re-scan, amount check, audit
 *   TOOL_CALL_LOOP              Spring AI ToolCallAdvisor: runs the tool loop, re-entering the
 *                               chain below for every model call
 *     TOOL_SCOPE_GUARDRAIL      checks offered tools and every requested tool call against scopes,
 *                               before the loop executes anything
 *       INPUT_GUARDRAIL         masks every message (user, system, tool results) right before the model
 *         ChatModelCallAdvisor  (Spring AI, LOWEST_PRECEDENCE) calls the model
 * </pre>
 *
 * Because the input guardrail sits inside the tool loop, tool results are masked on every
 * iteration, not just the first prompt.
 */
public final class GuardrailOrder {

    public static final int OUTPUT_GUARDRAIL = Ordered.HIGHEST_PRECEDENCE + 100;
    public static final int TOOL_CALL_LOOP = Ordered.HIGHEST_PRECEDENCE + 300;
    public static final int TOOL_SCOPE_GUARDRAIL = Ordered.HIGHEST_PRECEDENCE + 400;
    public static final int INPUT_GUARDRAIL = Ordered.HIGHEST_PRECEDENCE + 500;

    private GuardrailOrder() {
    }
}
