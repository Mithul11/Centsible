package com.centsible.tools;

import com.centsible.core.audit.ToolAuditLog;
import com.centsible.core.audit.ToolAuditOutcome;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.money.CurrencyMismatchException;
import com.centsible.core.money.InvalidAmountException;
import com.centsible.core.money.MoneyOutOfRangeException;
import com.centsible.tools.context.AgentContext;
import com.centsible.tools.context.ToolCallAuthorizer;
import com.centsible.tools.context.ToolScopeViolationException;
import com.centsible.tools.result.ToolResultLedger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;

import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Runs one tool call: resolves the {@link AgentContext} from the Spring AI {@link ToolContext} (the only source of
 * the user), checks the tool's scopes, runs the body and writes exactly one audit entry with the outcome.
 *
 * <p>Fails closed: no context means no call; a missing scope is audited as DENIED before any data is read;
 * domain errors become short messages for the model; anything unexpected is audited as ERROR and reported without
 * details.
 */
final class ToolInvoker {

    private static final Logger log = LoggerFactory.getLogger(ToolInvoker.class);
    private static final Pattern AGENT = Pattern.compile("[a-z0-9_-]{1,64}");

    private final ToolAuditLog audit;
    private final ToolCallAuthorizer authorizer;

    ToolInvoker(ToolAuditLog audit, ToolCallAuthorizer authorizer) {
        this.audit = audit;
        this.authorizer = authorizer;
    }

    <T> T run(String tool, ToolContext toolContext, Function<ToolCall, T> body) {
        AgentContext context = agentContext(tool, toolContext);
        ToolCall call = new ToolCall(context, ledger(toolContext), tool);
        try {
            authorizer.authorize(context, tool);
        } catch (ToolScopeViolationException e) {
            record(call, tool, ToolAuditOutcome.DENIED);
            throw e;
        }
        T result;
        try {
            result = body.apply(call);
        } catch (ToolCallException e) {
            record(call, tool, e.outcome());
            throw e;
        } catch (NotFoundException e) {
            record(call, tool, ToolAuditOutcome.NOT_FOUND);
            throw new ToolCallException(ToolAuditOutcome.NOT_FOUND, e.getMessage());
        } catch (DomainValidationException | ConflictException | InvalidAmountException | MoneyOutOfRangeException
                 | CurrencyMismatchException e) {
            record(call, tool, ToolAuditOutcome.INVALID);
            throw new ToolCallException(ToolAuditOutcome.INVALID, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Tool {} failed for agent {}: {}", tool, agentName(context), e.getClass().getSimpleName());
            record(call, tool, ToolAuditOutcome.ERROR);
            throw new ToolCallException(ToolAuditOutcome.ERROR, "The tool failed; try again later.");
        }
        record(call, tool, ToolAuditOutcome.OK);
        return result;
    }

    private void record(ToolCall call, String tool, ToolAuditOutcome outcome) {
        audit.record(new ToolAuditLog.Entry(call.userId(), agentName(call.context()), tool, outcome, call.summary()));
    }

    /** The agent context is put in the ToolContext by the guarded client; it is never read from tool arguments. */
    private static AgentContext agentContext(String tool, ToolContext toolContext) {
        Map<String, Object> values = toolContext == null ? null : toolContext.getContext();
        Object value = values == null ? null : values.get(AgentContext.TOOL_CONTEXT_KEY);
        if (value instanceof AgentContext context) {
            return context;
        }
        throw new ToolScopeViolationException(tool, "no agent context on the call");
    }

    private static ToolResultLedger ledger(ToolContext toolContext) {
        Map<String, Object> values = toolContext == null ? null : toolContext.getContext();
        Object value = values == null ? null : values.get(ToolResultLedger.TOOL_CONTEXT_KEY);
        return value instanceof ToolResultLedger ledger ? ledger : null;
    }

    private static String agentName(AgentContext context) {
        String name = context.agentName().strip().toLowerCase(Locale.ROOT);
        return AGENT.matcher(name).matches() ? name : "unknown";
    }
}
