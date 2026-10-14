package com.centsible.core.plan;

import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.money.Money;
import com.centsible.core.plan.PlanService.EventDetails;
import com.centsible.core.plan.PlanService.EventView;
import com.centsible.core.plan.PlanService.PlanView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link PlanService} with mocked repositories (no Docker here; PlanningIT covers Postgres, the version column and
 * the database trigger that freezes approved plans). The mocks echo saved entities back, so versions stay at 0.
 */
class PlanServiceTest {

    private static final UUID USER = new UUID(1, 1);
    private static final UUID OTHER_USER = new UUID(1, 2);
    private static final Instant NOW = Instant.parse("2026-10-13T04:30:00Z");

    private final PlannedEventRepository events = mock(PlannedEventRepository.class);
    private final MonthlyPlanRepository plans = mock(MonthlyPlanRepository.class);
    private final PlanService service = new PlanService(events, plans, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void echoSaves() {
        when(plans.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(events.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static List<PlanLine> lines() {
        return List.of(new PlanLine(PlanLine.Kind.INCOME, "Salary", Money.inr("100000")),
                new PlanLine(PlanLine.Kind.EXPENSE, " Rent ", Money.inr("25000.50")),
                new PlanLine(PlanLine.Kind.SAVING, "Trip", Money.inr("10000")));
    }

    private MonthlyPlan storedDraft() {
        MonthlyPlan plan = new MonthlyPlan(UUID.randomUUID(), USER, YearMonth.of(2026, 11), Money.INR, NOW);
        plan.replace(null, lines(), NOW);
        when(plans.findByIdAndUserId(plan.getId(), USER)).thenReturn(Optional.of(plan));
        when(plans.findByIdAndUserId(plan.getId(), OTHER_USER)).thenReturn(Optional.empty());
        return plan;
    }

    /** net = 1,00,000 - 25,000.50 - 10,000 = 64,999.50 */
    @Test
    void a_new_plan_is_always_a_draft_with_java_computed_totals() {
        PlanView view = service.createDraft(USER, YearMonth.of(2026, 11), "  ", lines());
        assertThat(view.status()).isEqualTo(MonthlyPlan.Status.DRAFT);
        assertThat(view.approvedAt()).isNull();
        assertThat(view.note()).isNull();
        assertThat(view.lines()).extracting(PlanLine::category).containsExactly("Salary", "Rent", "Trip");
        assertThat(view.totals().income()).isEqualTo(Money.inr("100000"));
        assertThat(view.totals().expense()).isEqualTo(Money.inr("25000.50"));
        assertThat(view.totals().saving()).isEqualTo(Money.inr("10000"));
        assertThat(view.totals().net()).isEqualTo(Money.inr("64999.50"));
    }

    @Test
    void approving_twice_is_a_conflict() {
        MonthlyPlan plan = storedDraft();
        PlanView approved = service.approve(USER, plan.getId(), 0);
        assertThat(approved.status()).isEqualTo(MonthlyPlan.Status.APPROVED);
        assertThat(approved.approvedAt()).isEqualTo(NOW);

        assertThatThrownBy(() -> service.approve(USER, plan.getId(), 0)).isInstanceOf(ConflictException.class);
        verify(plans, times(1)).saveAndFlush(any());
    }

    @Test
    void an_approved_plan_cannot_be_edited() {
        MonthlyPlan plan = storedDraft();
        service.approve(USER, plan.getId(), 0);

        assertThatThrownBy(() -> service.updateDraft(USER, plan.getId(), 0, "sneaky", List.of(
                new PlanLine(PlanLine.Kind.EXPENSE, "Gadgets", Money.inr("99999")))))
                .isInstanceOf(ConflictException.class);
        assertThat(service.getPlan(USER, plan.getId()).lines()).hasSize(3);
    }

    @Test
    void only_one_approved_plan_per_month() {
        MonthlyPlan plan = storedDraft();
        when(plans.existsByUserIdAndMonthStartAndStatus(USER, LocalDate.of(2026, 11, 1), MonthlyPlan.Status.APPROVED))
                .thenReturn(true);
        assertThatThrownBy(() -> service.approve(USER, plan.getId(), 0)).isInstanceOf(ConflictException.class);
        assertThat(plan.getStatus()).isEqualTo(MonthlyPlan.Status.DRAFT);
    }

    @Test
    void a_stale_version_is_rejected_for_edit_and_approval() {
        MonthlyPlan plan = storedDraft();
        assertThatThrownBy(() -> service.approve(USER, plan.getId(), 1))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> service.updateDraft(USER, plan.getId(), 1, null, lines()))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        verify(plans, never()).saveAndFlush(any());
    }

    @Test
    void another_users_plan_is_not_found_for_read_edit_and_approval() {
        MonthlyPlan plan = storedDraft();
        assertThatThrownBy(() -> service.getPlan(OTHER_USER, plan.getId())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.updateDraft(OTHER_USER, plan.getId(), 0, null, lines()))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.approve(OTHER_USER, plan.getId(), 0)).isInstanceOf(NotFoundException.class);
        assertThat(plan.getStatus()).isEqualTo(MonthlyPlan.Status.DRAFT);
    }

    @Test
    void plan_lines_must_be_positive_inr_and_at_most_100() {
        assertThatThrownBy(() -> service.createDraft(USER, YearMonth.of(2026, 11), null,
                List.of(new PlanLine(PlanLine.Kind.EXPENSE, "Rent", Money.inr("0")))))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.createDraft(USER, YearMonth.of(2026, 11), null,
                List.of(new PlanLine(PlanLine.Kind.EXPENSE, "Rent", Money.of("10", Currency.getInstance("USD"))))))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.createDraft(USER, YearMonth.of(2026, 11), null,
                List.of(new PlanLine(PlanLine.Kind.EXPENSE, "  ", Money.inr("1")))))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.createDraft(USER, YearMonth.of(2026, 11), null,
                List.of(new PlanLine(null, "Rent", Money.inr("1"))))).isInstanceOf(DomainValidationException.class);
        List<PlanLine> tooMany = new ArrayList<>(Collections.nCopies(101,
                new PlanLine(PlanLine.Kind.EXPENSE, "Misc", Money.inr("1"))));
        assertThatThrownBy(() -> service.createDraft(USER, YearMonth.of(2026, 11), null, tooMany))
                .isInstanceOf(DomainValidationException.class);
        assertThat(service.createDraft(USER, YearMonth.of(2026, 11), null, tooMany.subList(0, 100)).lines())
                .hasSize(100);
    }

    @Test
    void an_empty_draft_has_zero_totals() {
        PlanView view = service.createDraft(USER, YearMonth.of(2026, 11), null, null);
        assertThat(view.lines()).isEmpty();
        assertThat(view.totals().net().isZero()).isTrue();
    }

    // ------------------------------------------------------------------ planned events

    private PlannedEvent storedEvent() {
        PlannedEvent event = new PlannedEvent(UUID.randomUUID(), USER, NOW);
        event.apply("Insurance premium", PlannedEvent.Kind.EXPENSE, Money.inr("18000"), LocalDate.of(2027, 1, 15),
                "Insurance", null, NOW);
        when(events.findByIdAndUserId(event.getId(), USER)).thenReturn(Optional.of(event));
        when(events.findByIdAndUserId(event.getId(), OTHER_USER)).thenReturn(Optional.empty());
        return event;
    }

    @Test
    void cancelling_a_planned_event_keeps_it_and_is_idempotent() {
        PlannedEvent event = storedEvent();

        EventView cancelled = service.cancelEvent(USER, event.getId(), 0);
        assertThat(cancelled.status()).isEqualTo(PlannedEvent.Status.CANCELLED);
        assertThat(cancelled.amount()).isEqualTo(Money.inr("18000"));

        EventView again = service.cancelEvent(USER, event.getId(), 0);
        assertThat(again.status()).isEqualTo(PlannedEvent.Status.CANCELLED);
        verify(events, times(1)).saveAndFlush(any());
        verify(events, never()).delete(any());
        verify(events, never()).deleteById(any());
    }

    @Test
    void a_cancelled_event_cannot_be_changed() {
        PlannedEvent event = storedEvent();
        service.cancelEvent(USER, event.getId(), 0);
        assertThatThrownBy(() -> service.updateEvent(USER, event.getId(), 0, new EventDetails("Premium",
                PlannedEvent.Kind.EXPENSE, Money.inr("1"), LocalDate.of(2027, 1, 15), null, null)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void another_users_event_is_not_found_and_stale_versions_are_rejected() {
        PlannedEvent event = storedEvent();
        assertThatThrownBy(() -> service.getEvent(OTHER_USER, event.getId())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.cancelEvent(OTHER_USER, event.getId(), 0))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.cancelEvent(USER, event.getId(), 3))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(event.getStatus()).isEqualTo(PlannedEvent.Status.PLANNED);
    }

    @Test
    void an_event_keeps_its_currency_on_update() {
        PlannedEvent event = storedEvent();
        assertThatThrownBy(() -> service.updateEvent(USER, event.getId(), 0, new EventDetails("Premium",
                PlannedEvent.Kind.EXPENSE, Money.of("200", Currency.getInstance("USD")), LocalDate.of(2027, 1, 15),
                null, null))).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void event_listing_range_is_validated() {
        assertThatThrownBy(() -> service.listEvents(USER, LocalDate.of(2026, 10, 2), LocalDate.of(2026, 10, 1)))
                .isInstanceOf(DomainValidationException.class);
        // 3,660 days is allowed, 3,661 is not
        when(events.findByUserIdAndPlannedDateBetweenOrderByPlannedDateAscCreatedAtAsc(any(), any(), any()))
                .thenReturn(List.of());
        LocalDate from = LocalDate.of(2026, 1, 1);
        assertThat(service.listEvents(USER, from, from.plusDays(3660))).isEmpty();
        assertThatThrownBy(() -> service.listEvents(USER, from, from.plusDays(3661)))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void a_draft_can_be_discarded_and_is_then_frozen() {
        MonthlyPlan plan = storedDraft();

        PlanView discarded = service.discard(USER, plan.getId(), 0L);

        assertThat(discarded.status()).isEqualTo(MonthlyPlan.Status.DISCARDED);
        assertThat(discarded.approvedAt()).isNull();
        assertThat(discarded.lines()).hasSize(3);
        assertThatThrownBy(() -> service.updateDraft(USER, plan.getId(), 0, null, lines()))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.approve(USER, plan.getId(), 0)).isInstanceOf(ConflictException.class);
        verify(plans, times(1)).saveAndFlush(any());
    }

    @Test
    void discarding_twice_returns_the_discarded_plan_without_writing() {
        MonthlyPlan plan = storedDraft();
        service.discard(USER, plan.getId(), null);
        assertThat(service.discard(USER, plan.getId(), null).status()).isEqualTo(MonthlyPlan.Status.DISCARDED);
        verify(plans, times(1)).saveAndFlush(any());
    }

    @Test
    void an_approved_plan_cannot_be_discarded() {
        MonthlyPlan plan = storedDraft();
        service.approve(USER, plan.getId(), 0);

        assertThatThrownBy(() -> service.discard(USER, plan.getId(), null)).isInstanceOf(ConflictException.class);
        assertThat(plan.getStatus()).isEqualTo(MonthlyPlan.Status.APPROVED);
    }

    @Test
    void discard_checks_owner_and_version() {
        MonthlyPlan plan = storedDraft();
        assertThatThrownBy(() -> service.discard(OTHER_USER, plan.getId(), null))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.discard(USER, plan.getId(), 3L))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(plan.getStatus()).isEqualTo(MonthlyPlan.Status.DRAFT);
        verify(plans, never()).saveAndFlush(any());
    }

    @Test
    void discarded_plans_are_listed_only_on_request() {
        MonthlyPlan kept = storedDraft();
        MonthlyPlan dropped = storedDraft();
        service.discard(USER, dropped.getId(), null);
        when(plans.findByUserIdOrderByMonthStartDescCreatedAtAsc(USER)).thenReturn(List.of(kept, dropped));

        assertThat(service.listPlans(USER, null)).extracting(PlanView::id).containsExactly(kept.getId());
        assertThat(service.listPlans(USER, null, true)).extracting(PlanView::id)
                .containsExactly(kept.getId(), dropped.getId());
    }
}
