package com.centsible.agents.guardrail.amount;

import com.centsible.core.money.Money;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Request-scoped record of the numbers the model was given: every number in every tool result,
 * plus amounts the user typed in their own question (so the reply may echo them).
 *
 * <p>The output guardrail checks each amount in the reply against this ledger. Tools can record
 * exact values with {@link #recordAmount}; the input guardrail also records the raw text of every
 * tool result it sees, so the ledger is complete even if a tool forgets.
 *
 * <p>In memory only, discarded when the request ends. Holds numbers, never identifiers or text.
 */
public final class ToolResultLedger {

    /** Key under which the ledger is exposed in the Spring AI {@code ToolContext}. */
    public static final String TOOL_CONTEXT_KEY = "centsible.toolResultLedger";

    /** Source label for amounts taken from the user's own message. */
    public static final String USER_INPUT = "user-input";

    private final List<Entry> entries = new ArrayList<>();
    private final Set<String> recordedToolCallIds = new HashSet<>();

    /** One known number and where it came from (tool name or {@link #USER_INPUT}). */
    public record Entry(String source, BigDecimal value) {
        public Entry {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(value, "value");
        }
    }

    public synchronized void recordAmount(String toolName, BigDecimal value) {
        entries.add(new Entry(toolName, value));
    }

    public synchronized void recordAmount(String toolName, Money money) {
        recordAmount(toolName, money.toBigDecimal());
    }

    /** Records every number in a tool's result text (JSON or formatted). */
    public synchronized void recordToolResult(String toolName, String resultText) {
        for (BigDecimal n : AmountExtractor.allNumbers(resultText)) {
            entries.add(new Entry(toolName, n));
        }
    }

    /**
     * Same as {@link #recordToolResult(String, String)} but ignores a tool call ID already recorded.
     * The tool loop resends earlier tool results on every iteration.
     */
    public synchronized void recordToolResult(String toolCallId, String toolName, String resultText) {
        if (toolCallId == null || recordedToolCallIds.add(toolCallId)) {
            recordToolResult(toolName, resultText);
        }
    }

    /** Records money amounts the user wrote themselves, e.g. "can I afford ₹50,000?". */
    public synchronized void recordUserInput(String userText) {
        for (BigDecimal n : AmountExtractor.moneyAmounts(userText)) {
            entries.add(new Entry(USER_INPUT, n));
        }
        for (BigDecimal n : AmountExtractor.allNumbers(userText)) {
            entries.add(new Entry(USER_INPUT, n));
        }
    }

    public synchronized List<Entry> entries() {
        return List.copyOf(entries);
    }

    public synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    public synchronized void clear() {
        entries.clear();
        recordedToolCallIds.clear();
    }

    @Override
    public synchronized String toString() {
        return "ToolResultLedger[" + entries.size() + " values]";
    }
}
