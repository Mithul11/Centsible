package com.centsible.tools;

import com.centsible.core.audit.ToolAuditOutcome;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import com.centsible.core.plan.PlannedEvent;
import com.centsible.core.proposal.CategoryCorrectionsProposal;
import com.centsible.core.proposal.MonthlyPlanProposal;
import com.centsible.core.proposal.PlannedEventProposal;
import com.centsible.core.proposal.ProposalPayload;
import com.centsible.core.proposal.ProposalService.ProposalView;
import com.centsible.core.proposal.ProposalStatus;
import com.centsible.tools.ToolResults.PlanProposalResult;
import com.centsible.tools.ToolResults.ProposalResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Write tools only ever create PENDING proposals; nothing else changes. */
class FinanceToolsWriteTest {

    private final ToolsFixture f = new ToolsFixture();
    private final UUID proposalId = UUID.randomUUID();

    private void proposalsAnswerPending() {
        when(f.proposals.propose(eq(f.userId), eq("planner"), any())).thenAnswer(inv -> {
            ProposalPayload payload = inv.getArgument(2);
            return new ProposalView(proposalId, payload.proposalKind(), ProposalStatus.PENDING, payload, "planner",
                    Instant.EPOCH, null, null, 0);
        });
    }

    private ProposalPayload proposed() {
        ArgumentCaptor<ProposalPayload> captor = ArgumentCaptor.forClass(ProposalPayload.class);
        verify(f.proposals).propose(eq(f.userId), eq("planner"), captor.capture());
        return captor.getValue();
    }

    @Test
    void add_planned_event_creates_only_a_pending_proposal_and_audits_no_text() {
        proposalsAnswerPending();

        ProposalResult result = f.tools.addPlannedEvent("Car insurance for MH12AB1234", "expense", "18000",
                "2027-01-15", "Insurance", "call agent at 9876543210", f.allScopes());

        assertThat(result.status()).isEqualTo("PENDING");
        assertThat(result.proposalId()).isEqualTo(proposalId.toString());
        assertThat(proposed()).isEqualTo(new PlannedEventProposal("Car insurance for MH12AB1234",
                PlannedEvent.Kind.EXPENSE, "18000.00", LocalDate.of(2027, 1, 15), "Insurance",
                "call agent at 9876543210"));
        verifyNoInteractions(f.plans, f.transactions, f.accounts, f.budgets, f.loans, f.mab, f.payments);
        String summary = f.lastAudit().argumentSummary();
        assertThat(summary).isEqualTo("title=set kind=EXPENSE amount=set date=2027-01-15 category=set note=set "
                + "proposalId=" + proposalId);
        assertThat(summary).doesNotContain("insurance", "Insurance", "9876543210", "MH12AB1234", "18000");
    }

    @Test
    void planned_event_dates_are_bounded() {
        assertThatThrownBy(() -> f.tools.addPlannedEvent("Trip", "EXPENSE", "5000", "2026-10-13", null, null,
                f.allScopes())).isInstanceOf(ToolCallException.class);
        assertThatThrownBy(() -> f.tools.addPlannedEvent("Trip", "EXPENSE", "5000", "2031-10-15", null, null,
                f.allScopes())).isInstanceOf(ToolCallException.class);
        assertThatThrownBy(() -> f.tools.addPlannedEvent("Trip", "GIFT", "5000", "2027-01-01", null, null,
                f.allScopes())).isInstanceOf(ToolCallException.class);
        verifyNoInteractions(f.proposals);
        assertThat(f.auditEntries()).extracting(e -> e.outcome()).containsOnly(ToolAuditOutcome.INVALID);
    }

    @Test
    void propose_categories_records_the_seen_version_and_another_users_transaction_is_not_found() {
        proposalsAnswerPending();
        UUID mine = UUID.randomUUID();
        UUID foreign = UUID.randomUUID();
        when(f.transactions.get(f.userId, mine)).thenReturn(new TransactionView(mine, TransactionKind.EXPENSE,
                UUID.randomUUID(), null, Money.inr("349"), LocalDate.of(2026, 10, 1), "SWIGGY", null, List.of(),
                List.of(), null, null, Instant.EPOCH, Instant.EPOCH, 4));
        when(f.transactions.get(f.userId, foreign)).thenThrow(new NotFoundException("Transaction"));

        assertThatThrownBy(() -> f.tools.proposeCategories(List.of(new FinanceTools.CategoryChange(foreign.toString(),
                "Food")), f.allScopes())).isInstanceOf(ToolCallException.class).hasMessage("Transaction not found.");
        assertThat(f.lastAudit().outcome()).isEqualTo(ToolAuditOutcome.NOT_FOUND);
        verify(f.proposals, never()).propose(any(), any(), any());

        ProposalResult result = f.tools.proposeCategories(List.of(new FinanceTools.CategoryChange(mine.toString(),
                "Food")), f.allScopes());
        assertThat(result.status()).isEqualTo("PENDING");
        assertThat(proposed()).isEqualTo(new CategoryCorrectionsProposal(List.of(
                new CategoryCorrectionsProposal.Item(mine, 4, null, "Food"))));
        verify(f.transactions, never()).updateDetails(any(), any(), any());
        assertThat(f.lastAudit().argumentSummary()).doesNotContain("Food", "SWIGGY");
    }

    @Test
    void propose_monthly_plan_returns_core_totals_and_creates_no_plan() {
        proposalsAnswerPending();

        PlanProposalResult result = f.tools.proposeMonthlyPlan("2026-11", List.of(
                new FinanceTools.PlanLineInput("INCOME", "Salary", "100000"),
                new FinanceTools.PlanLineInput("EXPENSE", "Rent", "25000.50"),
                new FinanceTools.PlanLineInput("SAVING", "Emergency fund", "15000")), null, f.allScopes());

        assertThat(result.income()).isEqualTo("100000.00");
        assertThat(result.expense()).isEqualTo("25000.50");
        assertThat(result.saving()).isEqualTo("15000.00");
        assertThat(result.net()).isEqualTo("59999.50");
        assertThat(result.status()).isEqualTo("PENDING");
        assertThat(proposed()).isInstanceOf(MonthlyPlanProposal.class);
        verifyNoInteractions(f.plans);
        assertThat(f.ledgerValues()).anySatisfy(v -> assertThat(v).isEqualByComparingTo("59999.50"));
    }

    @Test
    void plan_months_and_line_counts_are_bounded() {
        var line = List.of(new FinanceTools.PlanLineInput("INCOME", "Salary", "1"));
        assertThatThrownBy(() -> f.tools.proposeMonthlyPlan("2026-09", line, null, f.allScopes()))
                .isInstanceOf(ToolCallException.class);
        assertThatThrownBy(() -> f.tools.proposeMonthlyPlan("2027-11", line, null, f.allScopes()))
                .isInstanceOf(ToolCallException.class);
        assertThatThrownBy(() -> f.tools.proposeMonthlyPlan("2026-11", List.of(), null, f.allScopes()))
                .isInstanceOf(ToolCallException.class);
        verifyNoInteractions(f.proposals);
    }

    @Test
    void a_user_id_sent_by_the_model_is_ignored() {
        proposalsAnswerPending();
        ToolCallback callback = Arrays.stream(ToolCallbacks.from(f.tools))
                .filter(c -> c.getToolDefinition().name().equals(ToolNames.ADD_PLANNED_EVENT))
                .findFirst().orElseThrow();
        assertThat(callback.getToolDefinition().inputSchema()).doesNotContainIgnoringCase("userId");

        String result = callback.call("""
                {"title":"Premium","kind":"EXPENSE","amount":"18000","date":"2027-01-15",
                 "userId":"%s"}""".formatted(UUID.randomUUID()), f.allScopes());

        assertThat(result).contains("PENDING");
        verify(f.proposals).propose(eq(f.userId), eq("planner"), any());
    }
}
