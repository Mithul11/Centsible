package com.centsible.agents.guardrail;

import com.centsible.agents.guardrail.pii.PiiType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * The reply after all guardrails ran.
 *
 * @param status            OK, FAILED_VERIFICATION (amounts did not match tool results; {@code text}
 *                          is a fixed notice, not the model's draft) or BLOCKED (a guardrail refused
 *                          the request, e.g. an out-of-scope tool call)
 * @param text              text safe to show: PII-masked, and never an unverified number
 * @param maskedInInput     PII type → findings masked/removed before the model saw the prompt
 * @param maskedInOutput    PII type → findings masked in the model's reply
 * @param unverifiedAmounts reply amounts with no tool source (empty unless FAILED_VERIFICATION)
 */
public record GuardedReply(
        Status status,
        String text,
        Map<PiiType, Integer> maskedInInput,
        Map<PiiType, Integer> maskedInOutput,
        List<BigDecimal> unverifiedAmounts) {

    public enum Status { OK, FAILED_VERIFICATION, BLOCKED }

    public static final String BLOCKED_REPLY = "I can't help with that request.";

    public GuardedReply {
        maskedInInput = Map.copyOf(maskedInInput);
        maskedInOutput = Map.copyOf(maskedInOutput);
        unverifiedAmounts = List.copyOf(unverifiedAmounts);
    }

    public boolean isOk() {
        return status == Status.OK;
    }
}
