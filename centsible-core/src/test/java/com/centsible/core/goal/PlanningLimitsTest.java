package com.centsible.core.goal;

import com.centsible.core.budget.BudgetRepository;
import com.centsible.core.budget.BudgetService;
import com.centsible.core.budget.BudgetService.CreateBudget;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.SupportedDates;
import com.centsible.core.goal.GoalService.AddContribution;
import com.centsible.core.goal.GoalService.CreateGoal;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentExecutor;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.money.Money;
import com.centsible.core.plan.MonthlyPlanRepository;
import com.centsible.core.plan.PlanService;
import com.centsible.core.plan.PlanService.EventDetails;
import com.centsible.core.plan.PlannedEvent;
import com.centsible.core.plan.PlannedEventRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Per-user caps on goals and budgets, and the supported date range for goals, contributions and planned events. */
class PlanningLimitsTest {

    private static final UUID USER = new UUID(1, 1);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-12T20:00:00Z"), ZoneOffset.UTC);

    private final SavingsGoalRepository goals = mock(SavingsGoalRepository.class);
    private final GoalContributionRepository contributions = mock(GoalContributionRepository.class);
    private final IdempotentExecutor idempotent = mock(IdempotentExecutor.class);
    private final GoalService goalService = new GoalService(goals, contributions, idempotent, CLOCK);

    private final BudgetRepository budgets = mock(BudgetRepository.class);
    private final BudgetService budgetService = new BudgetService(budgets, mock(LedgerReader.class), CLOCK);

    private final PlannedEventRepository events = mock(PlannedEventRepository.class);
    private final PlanService planService = new PlanService(events, mock(MonthlyPlanRepository.class), CLOCK);

    @Test
    void supported_dates_are_1970_to_2100_inclusive() {
        assertThat(SupportedDates.isSupported(LocalDate.of(1970, 1, 1))).isTrue();
        assertThat(SupportedDates.isSupported(LocalDate.of(2100, 12, 31))).isTrue();
        assertThat(SupportedDates.isSupported(LocalDate.of(1969, 12, 31))).isFalse();
        assertThat(SupportedDates.isSupported(LocalDate.of(2101, 1, 1))).isFalse();
        assertThat(SupportedDates.isSupported(null)).isFalse();
        assertThat(SupportedDates.require(null, "Date")).isNull();
    }

    @Test
    void the_101st_goal_is_rejected() {
        when(goals.countByUserId(USER)).thenReturn((long) GoalService.MAX_GOALS_PER_USER);
        assertThatThrownBy(() -> goalService.create(USER,
                new CreateGoal("Trip", Money.inr("50000"), LocalDate.of(2027, 3, 31))))
                .isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("100");
        verify(goals, never()).saveAndFlush(any());
    }

    @Test
    void goal_target_dates_outside_the_supported_range_are_rejected() {
        assertThatThrownBy(() -> goalService.create(USER,
                new CreateGoal("Trip", Money.inr("50000"), LocalDate.of(2101, 1, 1))))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> goalService.create(USER,
                new CreateGoal("Trip", Money.inr("50000"), LocalDate.MIN)))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void contribution_dates_before_1970_are_rejected_before_the_key_is_claimed() {
        assertThatThrownBy(() -> goalService.addContribution(USER, new UUID(5, 1), IdempotencyKey.of("k1"),
                new AddContribution(Money.inr("100"), LocalDate.of(1969, 12, 31), null)))
                .isInstanceOf(DomainValidationException.class);
        verify(idempotent, never()).execute(any(), any(), any(), any(), any(), any());
    }

    @Test
    void the_201st_budget_of_a_month_is_rejected() {
        when(budgets.countByUserIdAndMonthStart(USER, LocalDate.of(2026, 10, 1)))
                .thenReturn((long) BudgetService.MAX_BUDGETS_PER_MONTH);
        assertThatThrownBy(() -> budgetService.create(USER,
                new CreateBudget("Food", YearMonth.of(2026, 10), Money.inr("5000"), false)))
                .isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("200");
        verify(budgets, never()).saveAndFlush(any());
    }

    @Test
    void planned_event_dates_outside_the_supported_range_are_rejected() {
        assertThatThrownBy(() -> planService.createEvent(USER, new EventDetails("Insurance",
                PlannedEvent.Kind.EXPENSE, Money.inr("12000"), LocalDate.of(2101, 1, 1), null, null)))
                .isInstanceOf(DomainValidationException.class);
        verify(events, never()).saveAndFlush(any());
    }
}
