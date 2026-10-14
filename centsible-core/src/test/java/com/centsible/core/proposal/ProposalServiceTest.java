package com.centsible.core.proposal;

import com.centsible.core.categorization.CategoryCorrectionService;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.money.Money;
import com.centsible.core.plan.PlanLine;
import com.centsible.core.plan.PlanService;
import com.centsible.core.plan.PlannedEvent;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProposalServiceTest {

    private final ProposalRepository repo = mock(ProposalRepository.class);
    private final PlanService plans = mock(PlanService.class);
    private final CategoryCorrectionService corrections = mock(CategoryCorrectionService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-14T06:30:00Z"), ZoneOffset.UTC);
    private final ProposalService service = new ProposalService(repo, plans, corrections, clock);
    private final UUID userId = UUID.randomUUID();

    private final PlannedEventProposal event = new PlannedEventProposal("Premium", PlannedEvent.Kind.EXPENSE,
            "18000", LocalDate.of(2027, 1, 15), null, null);

    private Proposal stored(ProposalPayload payload) {
        Proposal p = new Proposal(UUID.randomUUID(), userId, payload.proposalKind(), ProposalPayloads.toJson(payload),
                "planner", Instant.EPOCH);
        when(repo.findByIdAndUserId(p.getId(), userId)).thenReturn(Optional.of(p));
        when(repo.saveAndFlush(p)).thenReturn(p);
        return p;
    }

    @Test
    void propose_stores_pending_and_touches_nothing_else() {
        when(repo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        var view = service.propose(userId, "planner", event);
        assertThat(view.status()).isEqualTo(ProposalStatus.PENDING);
        assertThat(view.payload()).isEqualTo(event);
        assertThat(view.decidedAt()).isNull();
        verifyNoInteractions(plans, corrections);
    }

    @Test
    void propose_rejects_bad_agent_names_and_too_many_pending() {
        assertThatThrownBy(() -> service.propose(userId, "Planner Bot!", event))
                .isInstanceOf(DomainValidationException.class);
        when(repo.countByUserIdAndStatus(userId, ProposalStatus.PENDING))
                .thenReturn((long) ProposalService.MAX_PENDING_PER_USER);
        assertThatThrownBy(() -> service.propose(userId, "planner", event))
                .isInstanceOf(DomainValidationException.class);
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void approving_a_planned_event_creates_it_once_and_a_second_decision_is_409() {
        Proposal p = stored(event);
        UUID eventId = UUID.randomUUID();
        when(plans.createEvent(any(), any())).thenReturn(new PlanService.EventView(eventId, "Premium",
                PlannedEvent.Kind.EXPENSE, Money.inr("18000"), LocalDate.of(2027, 1, 15), null, null,
                PlannedEvent.Status.PLANNED, Instant.EPOCH, Instant.EPOCH, 0));

        var view = service.approve(userId, p.getId());

        assertThat(view.status()).isEqualTo(ProposalStatus.APPROVED);
        assertThat(view.appliedRef()).isEqualTo(eventId);
        assertThat(view.decidedAt()).isEqualTo(Instant.parse("2026-10-14T06:30:00Z"));
        verify(plans).createEvent(userId, new PlanService.EventDetails("Premium", PlannedEvent.Kind.EXPENSE,
                Money.inr("18000"), LocalDate.of(2027, 1, 15), null, null));
        assertThatThrownBy(() -> service.approve(userId, p.getId()))
                .isInstanceOf(ConflictException.class).hasMessage("The proposal was already approved.");
        assertThatThrownBy(() -> service.reject(userId, p.getId())).isInstanceOf(ConflictException.class);
        verify(plans, org.mockito.Mockito.times(1)).createEvent(any(), any());
    }

    @Test
    void approving_a_monthly_plan_creates_a_draft_only() {
        MonthlyPlanProposal plan = new MonthlyPlanProposal(YearMonth.of(2026, 11), "Tight month",
                List.of(new MonthlyPlanProposal.Line(PlanLine.Kind.INCOME, "Salary", "100000")));
        Proposal p = stored(plan);
        UUID planId = UUID.randomUUID();
        when(plans.createDraft(any(), any(), any(), any())).thenReturn(new PlanService.PlanView(planId,
                YearMonth.of(2026, 11), com.centsible.core.plan.MonthlyPlan.Status.DRAFT, null, Money.INR, List.of(),
                PlanLine.Totals.of(List.of(), Money.INR), Instant.EPOCH, Instant.EPOCH, null, 0));

        assertThat(service.approve(userId, p.getId()).appliedRef()).isEqualTo(planId);
        verify(plans).createDraft(userId, YearMonth.of(2026, 11), "Tight month",
                List.of(new PlanLine(PlanLine.Kind.INCOME, "Salary", Money.inr("100000"))));
        verify(plans, never()).approve(any(), any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void approving_category_corrections_applies_each_with_its_version_and_a_rule() {
        UUID t1 = UUID.randomUUID();
        UUID t2 = UUID.randomUUID();
        Proposal p = stored(new CategoryCorrectionsProposal(List.of(
                new CategoryCorrectionsProposal.Item(t1, 3, null, "Food"),
                new CategoryCorrectionsProposal.Item(t2, 0, "Misc", "Travel"))));

        assertThat(service.approve(userId, p.getId()).appliedRef()).isNull();
        verify(corrections).correct(userId, t1, 3, "Food", true);
        verify(corrections).correct(userId, t2, 0, "Travel", true);
    }

    @Test
    void rejecting_applies_nothing_and_another_users_proposal_is_not_found() {
        Proposal p = stored(event);
        assertThat(service.reject(userId, p.getId()).status()).isEqualTo(ProposalStatus.REJECTED);
        verifyNoInteractions(plans, corrections);

        UUID other = UUID.randomUUID();
        assertThatThrownBy(() -> service.approve(other, p.getId())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.get(other, p.getId())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void payload_json_is_strict_and_revalidated() {
        String json = ProposalPayloads.toJson(event);
        assertThat(ProposalPayloads.fromJson(ProposalKind.PLANNED_EVENT, json)).isEqualTo(event);
        assertThatThrownBy(() -> ProposalPayloads.fromJson(ProposalKind.PLANNED_EVENT,
                json.replace("}", ",\"userId\":\"x\"}"))).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> ProposalPayloads.fromJson(ProposalKind.PLANNED_EVENT,
                json.replace("18000.00", "-1"))).isInstanceOf(DomainValidationException.class)
                .hasMessage("Amount must be positive.");
        assertThatThrownBy(() -> ProposalPayloads.fromJson(ProposalKind.MONTHLY_PLAN, json))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> new PlannedEventProposal("x", PlannedEvent.Kind.INCOME, "10.001",
                LocalDate.of(2027, 1, 1), null, null)).isInstanceOf(DomainValidationException.class);
    }
}
