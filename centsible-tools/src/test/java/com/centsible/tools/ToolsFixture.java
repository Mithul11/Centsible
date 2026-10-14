package com.centsible.tools;

import com.centsible.core.audit.ToolAuditLog;
import com.centsible.core.auth.Scope;
import com.centsible.core.budget.BudgetService;
import com.centsible.core.budget.SpendingHistoryService;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.loan.LoanService;
import com.centsible.core.mab.MabService;
import com.centsible.core.plan.PlanService;
import com.centsible.core.plan.PlanVsActualService;
import com.centsible.core.proposal.ProposalService;
import com.centsible.core.safespend.PaymentSimulationService;
import com.centsible.tools.context.AgentContext;
import com.centsible.tools.result.ToolResultLedger;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.model.ToolContext;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** FinanceTools over mocked core services, a fixed clock (2026-10-14 in India) and a real ToolResultLedger. */
class ToolsFixture {

    final UUID userId = UUID.randomUUID();
    final ToolAuditLog audit = mock(ToolAuditLog.class);
    final AccountService accounts = mock(AccountService.class);
    final TransactionService transactions = mock(TransactionService.class);
    final BudgetService budgets = mock(BudgetService.class);
    final SpendingHistoryService spending = mock(SpendingHistoryService.class);
    final LoanService loans = mock(LoanService.class);
    final MabService mab = mock(MabService.class);
    final PaymentSimulationService payments = mock(PaymentSimulationService.class);
    final PlanService plans = mock(PlanService.class);
    final PlanVsActualService planVsActual = mock(PlanVsActualService.class);
    final ProposalService proposals = mock(ProposalService.class);
    final Clock clock = Clock.fixed(Instant.parse("2026-10-14T06:30:00Z"), ZoneOffset.UTC);
    final ToolResultLedger ledger = new ToolResultLedger();

    final FinanceTools tools = new FinanceTools(audit, accounts, transactions, budgets, spending, loans, mab, payments,
            plans, planVsActual, proposals, clock);

    Object[] allServices() {
        return new Object[] {accounts, transactions, budgets, spending, loans, mab, payments, plans, planVsActual,
                proposals};
    }

    ToolContext context(Scope... scopes) {
        Set<Scope> set = scopes.length == 0 ? Set.of() : EnumSet.of(scopes[0], scopes);
        return new ToolContext(Map.of(
                AgentContext.TOOL_CONTEXT_KEY, new AgentContext(userId, "planner", set),
                ToolResultLedger.TOOL_CONTEXT_KEY, ledger));
    }

    ToolContext allScopes() {
        return context(Scope.values());
    }

    /** Every audit entry written so far. */
    List<ToolAuditLog.Entry> auditEntries() {
        ArgumentCaptor<ToolAuditLog.Entry> captor = ArgumentCaptor.forClass(ToolAuditLog.Entry.class);
        verify(audit, atLeastOnce()).record(captor.capture());
        return captor.getAllValues();
    }

    ToolAuditLog.Entry lastAudit() {
        List<ToolAuditLog.Entry> all = auditEntries();
        return all.get(all.size() - 1);
    }

    List<BigDecimal> ledgerValues() {
        return ledger.entries().stream().map(ToolResultLedger.Entry::value).toList();
    }
}
