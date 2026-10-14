package com.centsible.core.audit;

import com.centsible.core.common.DomainValidationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Writes the tool audit log. Each entry is committed in its own transaction, so a denied or failed call is recorded
 * even when the caller's work rolls back.
 *
 * <p>The argument summary is checked against a strict character set (identifiers, dates, numbers, {@code key=value}
 * pairs separated by single spaces): a sentence, a description or an e-mail address cannot be stored. The database
 * enforces the same rule.
 */
@Service
public class ToolAuditLog {

    public static final int MAX_SUMMARY_LENGTH = 500;

    static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,64}");
    static final Pattern TOOL = Pattern.compile("[a-z0-9_]{1,64}");
    static final Pattern SUMMARY = Pattern.compile("([A-Za-z][A-Za-z0-9_]*=[A-Za-z0-9_:,.+-]+( [A-Za-z][A-Za-z0-9_]*=[A-Za-z0-9_:,.+-]+)*)?");

    private final ToolAuditRepository entries;
    private final Clock clock;

    public ToolAuditLog(ToolAuditRepository entries, Clock clock) {
        this.entries = entries;
        this.clock = clock;
    }

    /** Stored, not free-form: what one call was about. */
    public record Entry(UUID userId, String agent, String tool, ToolAuditOutcome outcome, String argumentSummary) {
        public Entry {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(outcome, "outcome");
            if (agent == null || !NAME.matcher(agent).matches()) {
                throw new DomainValidationException("Audit agent name must match " + NAME.pattern() + ".");
            }
            if (tool == null || !TOOL.matcher(tool).matches()) {
                throw new DomainValidationException("Audit tool name must match " + TOOL.pattern() + ".");
            }
            argumentSummary = argumentSummary == null ? "" : argumentSummary;
            if (argumentSummary.length() > MAX_SUMMARY_LENGTH || !SUMMARY.matcher(argumentSummary).matches()) {
                throw new DomainValidationException("Audit argument summary must be key=value tokens only.");
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Entry entry) {
        entries.save(new ToolAuditEntry(UUID.randomUUID(), entry.userId(), entry.agent(), entry.tool(),
                entry.outcome(), entry.argumentSummary(), clock.instant().truncatedTo(ChronoUnit.MICROS)));
    }

    /** The user's latest 100 entries, newest first. */
    @Transactional(readOnly = true)
    public List<ToolAuditEntry> recent(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return entries.findTop100ByUserIdOrderByCreatedAtDesc(userId);
    }
}
