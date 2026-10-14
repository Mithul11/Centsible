package com.centsible.agents.guardrail.amount;

import com.centsible.tools.result.ToolResultLedger;

import java.math.BigDecimal;
import java.util.List;

/**
 * Outcome of checking a reply's amounts against the {@link ToolResultLedger}.
 *
 * @param checked    number of money amounts found in the reply
 * @param unverified amounts in the reply that no tool result (or the user) supplied
 */
public record AmountVerification(int checked, List<BigDecimal> unverified) {

    public AmountVerification {
        unverified = List.copyOf(unverified);
    }

    public boolean passed() {
        return unverified.isEmpty();
    }
}
