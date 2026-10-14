package com.centsible.agents.testing;

import com.centsible.agents.chat.AgentToolCallbacks;
import com.centsible.agents.chat.Supervisor;
import com.centsible.agents.guardrail.GuardedChatClientFactory;
import com.centsible.agents.guardrail.audit.GuardrailAuditEvent;
import com.centsible.agents.guardrail.pii.PiiMasker;
import com.centsible.core.audit.ToolAuditLog;
import com.centsible.core.budget.BudgetService;
import com.centsible.core.budget.SpendingHistoryService;
import com.centsible.core.deals.DealSearchService;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerCommands.TransactionFilter;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.loan.LoanService;
import com.centsible.core.mab.MabService;
import com.centsible.core.money.Money;
import com.centsible.core.plan.PlanService;
import com.centsible.core.plan.PlanVsActualService;
import com.centsible.core.proposal.CategoryCorrectionsProposal;
import com.centsible.core.proposal.MonthlyPlanProposal;
import com.centsible.core.proposal.ProposalKind;
import com.centsible.core.proposal.ProposalPayload;
import com.centsible.core.proposal.ProposalService;
import com.centsible.core.proposal.ProposalService.ProposalView;
import com.centsible.core.proposal.ProposalStatus;
import com.centsible.core.safespend.Affordability;
import com.centsible.core.safespend.PaymentSimulationService;
import com.centsible.core.safespend.SafeToSpendCalculator;
import com.centsible.tools.DealsTools;
import com.centsible.tools.FinanceTools;
import com.centsible.tools.ToolScopes;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.data.domain.PageImpl;

import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The real {@link FinanceTools} (scope checks, audit, ledger recording) over core services stubbed with the demo
 * user's data, wired to a real {@link Supervisor} through the real guarded client with {@link ToolScopes}.
 * Proposals are captured, never applied.
 */
public final class DemoFinanceFixture {

    public final UUID userId = UUID.randomUUID();
    public final DemoData data = new DemoData();
    public final List<ProposalView> proposals = Collections.synchronizedList(new ArrayList<>());
    public final List<ToolAuditLog.Entry> toolAudit = Collections.synchronizedList(new ArrayList<>());
    public final List<GuardrailAuditEvent> guardrailAudit = Collections.synchronizedList(new ArrayList<>());
    public final FinanceTools tools;
    public final FakeDealSearchClient search = new FakeDealSearchClient();
    public final DealsTools dealsTools;

    public DemoFinanceFixture() {
        AccountService accounts = mock(AccountService.class);
        TransactionService transactions = mock(TransactionService.class);
        BudgetService budgets = mock(BudgetService.class);
        SpendingHistoryService spending = mock(SpendingHistoryService.class);
        LoanService loans = mock(LoanService.class);
        PlanService plans = mock(PlanService.class);
        ProposalService proposalService = mock(ProposalService.class);
        PaymentSimulationService payments = mock(PaymentSimulationService.class);
        when(payments.affordability(eq(userId), any())).thenAnswer(i -> Affordability.of(safeToSpend(),
                i.getArgument(1)));

        when(accounts.listAccounts(userId)).thenAnswer(i -> List.of(new AccountView(data.accountId,
                data.dataset.accountName(), AccountType.BANK, Money.INR, data.balance(), DemoData.NOW, 0)));
        when(transactions.search(eq(userId), any(), anyInt(), anyInt())).thenAnswer(i ->
                search(i.getArgument(1), i.getArgument(3)));
        when(transactions.get(eq(userId), any())).thenAnswer(i -> data.views.stream()
                .filter(v -> v.id().equals(i.getArgument(1))).findFirst()
                .orElseThrow(() -> new com.centsible.core.common.NotFoundException("Transaction")));
        when(spending.monthly(eq(userId), any(), anyInt())).thenAnswer(i ->
                data.spending(i.getArgument(1), i.getArgument(2)));
        when(budgets.list(eq(userId), any())).thenAnswer(i -> data.budgets((YearMonth) i.getArgument(1)));
        when(loans.list(userId)).thenReturn(List.of(data.loan));
        when(loans.status(userId, data.loan.id())).thenAnswer(i -> data.loanStatus());
        when(plans.listEvents(eq(userId), any(), any())).thenAnswer(i -> Stream.of(data.plannedEvent)
                .filter(e -> !e.date().isBefore(i.getArgument(1)) && !e.date().isAfter(i.getArgument(2))).toList());
        when(proposalService.propose(eq(userId), anyString(), any())).thenAnswer(i -> {
            ProposalPayload payload = i.getArgument(2);
            ProposalView view = new ProposalView(UUID.randomUUID(), kindOf(payload), ProposalStatus.PENDING, payload,
                    i.getArgument(1), DemoData.NOW, null, null, 0);
            proposals.add(view);
            return view;
        });

        ToolAuditLog audit = mock(ToolAuditLog.class);
        org.mockito.Mockito.doAnswer(i -> toolAudit.add(i.getArgument(0))).when(audit).record(any());
        tools = new FinanceTools(audit, accounts, transactions, budgets, spending, loans,
                mock(MabService.class), payments, plans, mock(PlanVsActualService.class),
                proposalService, Clock.fixed(DemoData.NOW, ZoneOffset.UTC));
        dealsTools = new DealsTools(audit, new DealSearchService(search, Clock.fixed(DemoData.NOW, ZoneOffset.UTC)));
    }

    /** This month's safe-to-spend for the demo user, computed by centsible-core. */
    public SafeToSpendCalculator.Result safeToSpend() {
        return safeToSpend(data);
    }

    public static SafeToSpendCalculator.Result safeToSpend(DemoData data) {
        return SafeToSpendCalculator.compute(DemoData.TODAY, new SafeToSpendCalculator.Inputs(data.balance(),
                data.upcomingEmis(30), Money.zeroInr(), Money.zeroInr(), Money.zeroInr()));
    }

    public GuardedChatClientFactory factory() {
        return new GuardedChatClientFactory(PiiMasker.withDefaultDetectors(), ToolScopes.authorizer(),
                guardrailAudit::add, ToolCallingManager.builder().build());
    }

    public Supervisor supervisor(ChatModel model) {
        return new Supervisor(factory().create(model), AgentToolCallbacks.of(tools, dealsTools), true);
    }

    private PageImpl<TransactionView> search(TransactionFilter f, int size) {
        List<TransactionView> matches = data.views.stream()
                .filter(v -> f.from() == null || !v.date().isBefore(f.from()))
                .filter(v -> f.to() == null || !v.date().isAfter(f.to()))
                .filter(v -> f.category() == null || f.category().equalsIgnoreCase(v.category()))
                .filter(v -> f.minAmount() == null || v.amount().isGreaterThanOrEqualTo(f.minAmount()))
                .filter(v -> f.maxAmount() == null || v.amount().isLessThanOrEqualTo(f.maxAmount()))
                .sorted(Comparator.comparing(TransactionView::date).reversed()).toList();
        return new PageImpl<>(matches.stream().limit(size).toList(),
                org.springframework.data.domain.PageRequest.of(0, size), matches.size());
    }

    private static ProposalKind kindOf(ProposalPayload payload) {
        if (payload instanceof CategoryCorrectionsProposal) {
            return ProposalKind.CATEGORY_CORRECTIONS;
        }
        return payload instanceof MonthlyPlanProposal ? ProposalKind.MONTHLY_PLAN : ProposalKind.PLANNED_EVENT;
    }
}
