package com.centsible.tools;

import com.centsible.core.audit.ToolAuditOutcome;
import com.centsible.core.money.Money;
import com.centsible.core.proposal.ProposalAmounts;
import com.centsible.tools.context.AgentContext;
import com.centsible.tools.result.ToolResultLedger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One tool invocation: who it is for (only ever from the {@link AgentContext}), argument parsing with bounds, the
 * audit summary and recording of returned amounts in the request's {@link ToolResultLedger}.
 *
 * <p>The audit summary is built only by the parse methods here, from <em>parsed</em> values: identifiers, dates,
 * months and counts are written as is; amounts and text are written as {@code key=set}; an argument that fails
 * to parse is written as {@code key=invalid}. Raw model input never reaches the audit log.
 */
public final class ToolCall {

    private static final Pattern KEY = Pattern.compile("[a-zA-Z][a-zA-Z0-9_]{0,40}");

    private final AgentContext context;
    private final ToolResultLedger ledger;
    private final String tool;
    private final List<String> summary = new ArrayList<>();

    ToolCall(AgentContext context, ToolResultLedger ledger, String tool) {
        this.context = context;
        this.ledger = ledger;
        this.tool = tool;
    }

    /** The user every read and proposal is scoped to. */
    public UUID userId() {
        return context.userId();
    }

    public AgentContext context() {
        return context;
    }

    // ------------------------------------------------------------------ results

    /** Records the amount in the ledger and returns it as a plain string; null stays null. */
    public String money(Money amount) {
        if (amount == null) {
            return null;
        }
        if (ledger != null) {
            ledger.recordAmount(tool, amount);
        }
        return amount.toPlainString();
    }

    /** Records a computed non-money number (e.g. a percentage) and returns it as a plain string. */
    public String number(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (ledger != null) {
            ledger.recordAmount(tool, value);
        }
        return value.toPlainString();
    }

    // ------------------------------------------------------------------ arguments

    /** Optional UUID. */
    public UUID optionalId(String key, String raw) {
        if (isBlank(raw)) {
            return null;
        }
        try {
            UUID id = UUID.fromString(raw.strip());
            note(key, id.toString());
            return id;
        } catch (IllegalArgumentException e) {
            throw invalid(key, key + " must be an ID returned by another tool.");
        }
    }

    public UUID requiredId(String key, String raw) {
        UUID id = optionalId(key, raw);
        if (id == null) {
            throw invalid(key, key + " is required.");
        }
        return id;
    }

    /** Optional ISO date within {@code [min, max]}. */
    public LocalDate optionalDate(String key, String raw, LocalDate min, LocalDate max) {
        if (isBlank(raw)) {
            return null;
        }
        LocalDate date;
        try {
            date = LocalDate.parse(raw.strip());
        } catch (DateTimeParseException e) {
            throw invalid(key, key + " must be a date like 2026-01-31.");
        }
        if (date.isBefore(min) || date.isAfter(max)) {
            throw invalid(key, key + " must be between " + min + " and " + max + ".");
        }
        note(key, date.toString());
        return date;
    }

    public LocalDate requiredDate(String key, String raw, LocalDate min, LocalDate max) {
        LocalDate date = optionalDate(key, raw, min, max);
        if (date == null) {
            throw invalid(key, key + " is required.");
        }
        return date;
    }

    /** Optional {@code yyyy-MM} within {@code [min, max]}; {@code fallback} when absent. */
    public YearMonth month(String key, String raw, YearMonth fallback, YearMonth min, YearMonth max) {
        YearMonth month;
        if (isBlank(raw)) {
            month = fallback;
        } else {
            try {
                month = YearMonth.parse(raw.strip());
            } catch (DateTimeParseException e) {
                throw invalid(key, key + " must be a month like 2026-01.");
            }
        }
        if (month == null) {
            throw invalid(key, key + " is required.");
        }
        if (month.isBefore(min) || month.isAfter(max)) {
            throw invalid(key, key + " must be between " + min + " and " + max + ".");
        }
        note(key, month.toString());
        return month;
    }

    /** Optional whole number within {@code [min, max]}; {@code fallback} when absent. */
    public int count(String key, Integer raw, int fallback, int min, int max) {
        int value = raw == null ? fallback : raw;
        if (value < min || value > max) {
            throw invalid(key, key + " must be between " + min + " and " + max + ".");
        }
        note(key, Integer.toString(value));
        return value;
    }

    /** A positive INR amount in whole paise below the per-request cap. Audited as {@code key=set}. */
    public Money requiredAmount(String key, String raw) {
        if (isBlank(raw)) {
            throw invalid(key, key + " is required.");
        }
        Money amount;
        try {
            amount = ProposalAmounts.parse(raw.strip().replace(",", ""), key);
        } catch (RuntimeException e) {
            throw invalid(key, key + " must be a positive rupee amount like 1500 or 1500.50.");
        }
        note(key, "set");
        return amount;
    }

    public Money optionalAmount(String key, String raw) {
        return isBlank(raw) ? null : requiredAmount(key, raw);
    }

    /** Optional short text (category, title, note). Audited as {@code key=set}, never the text itself. */
    public String optionalText(String key, String raw, int maxLength) {
        if (isBlank(raw)) {
            return null;
        }
        String text = raw.strip();
        if (text.length() > maxLength) {
            throw invalid(key, key + " must be at most " + maxLength + " characters.");
        }
        note(key, "set");
        return text;
    }

    public String requiredText(String key, String raw, int maxLength) {
        String text = optionalText(key, raw, maxLength);
        if (text == null) {
            throw invalid(key, key + " is required.");
        }
        return text;
    }

    /** One of the enum's constants, case-insensitive. */
    public <E extends Enum<E>> E requiredEnum(String key, String raw, Class<E> type) {
        if (isBlank(raw)) {
            throw invalid(key, key + " is required.");
        }
        try {
            E value = Enum.valueOf(type, raw.strip().toUpperCase(Locale.ROOT));
            note(key, value.name());
            return value;
        } catch (IllegalArgumentException e) {
            throw invalid(key, key + " must be one of " + List.of(type.getEnumConstants()) + ".");
        }
    }

    /** Adds {@code key=value} where value is already safe (an ID, a date, a count, an enum name). */
    public void note(String key, String value) {
        if (KEY.matcher(key).matches()) {
            summary.add(key + "=" + value);
        }
    }

    public ToolCallException invalid(String key, String message) {
        note(key, "invalid");
        return new ToolCallException(ToolAuditOutcome.INVALID, message);
    }

    /** The audit summary: space-separated {@code key=value} tokens, truncated to whole tokens. */
    String summary() {
        StringBuilder out = new StringBuilder();
        for (String token : summary) {
            if (out.length() + token.length() + 1 > 480) {
                out.append(out.isEmpty() ? "" : " ").append("truncated=true");
                break;
            }
            out.append(out.isEmpty() ? "" : " ").append(token);
        }
        return out.toString();
    }

    private static boolean isBlank(String raw) {
        return raw == null || raw.isBlank();
    }
}
