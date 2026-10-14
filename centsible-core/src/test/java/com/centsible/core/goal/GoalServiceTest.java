package com.centsible.core.goal;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.goal.GoalCalculator.GoalProgress;
import com.centsible.core.goal.GoalService.AddContribution;
import com.centsible.core.goal.GoalService.UpdateGoal;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentExecutor;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** {@link GoalService} with mocked repositories: how contributions are split around the India month start. */
class GoalServiceTest {

    private static final UUID USER = new UUID(1, 1);
    private static final UUID OTHER_USER = new UUID(1, 2);

    private final SavingsGoalRepository goals = mock(SavingsGoalRepository.class);
    private final GoalContributionRepository contributions = mock(GoalContributionRepository.class);
    private final IdempotentExecutor idempotent = mock(IdempotentExecutor.class);

    private GoalService serviceAt(String instant) {
        return new GoalService(goals, contributions, idempotent, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    private SavingsGoal goal(String target, LocalDate targetDate, Object... dateAmountPairs) {
        SavingsGoal goal = new SavingsGoal(UUID.randomUUID(), USER, "Trip", Money.inr(target), targetDate,
                Instant.EPOCH);
        when(goals.findByIdAndUserId(goal.getId(), USER)).thenReturn(Optional.of(goal));
        when(goals.findByIdAndUserId(goal.getId(), OTHER_USER)).thenReturn(Optional.empty());
        List<GoalContribution> rows = new java.util.ArrayList<>();
        for (int i = 0; i < dateAmountPairs.length; i += 2) {
            rows.add(new GoalContribution(UUID.randomUUID(), USER, goal.getId(), Money.inr((String) dateAmountPairs[i + 1]),
                    (LocalDate) dateAmountPairs[i], null, "k" + i, Instant.EPOCH));
        }
        when(contributions.findByUserIdAndGoalIdOrderByContributionDateAscCreatedAtAsc(USER, goal.getId()))
                .thenReturn(rows);
        return goal;
    }

    /**
     * Target 12,000 by 31 Dec 2026, one contribution of 3,000 dated 31 Oct.
     * At 23:30 IST on 31 Oct (18:00Z): months Oct..Dec = 3; before = 0; this month = 3,000;
     *   required = 12,000 / 3 = 4,000; still = 4,000 - 3,000 = 1,000.
     * At 00:00 IST on 1 Nov (18:30Z, still 31 Oct in UTC): months Nov..Dec = 2; before = 3,000; this month = 0;
     *   required = 9,000 / 2 = 4,500; still = 4,500.
     */
    @Test
    void contributions_are_bucketed_by_the_india_month() {
        SavingsGoal goal = goal("12000", LocalDate.of(2026, 12, 31), LocalDate.of(2026, 10, 31), "3000");

        GoalProgress lateOctober = serviceAt("2026-10-31T18:00:00Z").get(USER, goal.getId()).progress();
        assertThat(lateOctober.monthsRemaining()).isEqualTo(3);
        assertThat(lateOctober.contributedThisMonth()).isEqualTo(Money.inr("3000"));
        assertThat(lateOctober.requiredMonthly()).isEqualTo(Money.inr("4000"));
        assertThat(lateOctober.stillToSaveThisMonth()).isEqualTo(Money.inr("1000"));

        GoalProgress firstOfNovember = serviceAt("2026-10-31T18:30:00Z").get(USER, goal.getId()).progress();
        assertThat(firstOfNovember.monthsRemaining()).isEqualTo(2);
        assertThat(firstOfNovember.contributedThisMonth().isZero()).isTrue();
        assertThat(firstOfNovember.requiredMonthly()).isEqualTo(Money.inr("4500"));
        assertThat(firstOfNovember.stillToSaveThisMonth()).isEqualTo(Money.inr("4500"));
    }

    @Test
    void contributions_dated_after_the_as_of_day_are_ignored() {
        // as of 13 Oct: 30 Sep 1,000 (before) + 1 Oct 500 (this month); 20 Oct 9,999 is in the future -> saved 1,500
        SavingsGoal goal = goal("6000", LocalDate.of(2026, 12, 31),
                LocalDate.of(2026, 9, 30), "1000", LocalDate.of(2026, 10, 1), "500", LocalDate.of(2026, 10, 20), "9999");
        when(goals.findByUserIdAndArchivedAtIsNullOrderByTargetDateAscCreatedAtAsc(USER)).thenReturn(List.of(goal));

        List<GoalProgress> progress = serviceAt("2026-10-13T00:00:00Z").progressAsOf(USER, LocalDate.of(2026, 10, 13));

        // required = (6,000 - 1,000) / 3 = 1,666.666... -> 1666.6667; still = 1,666.6667 - 500 = 1,166.6667
        assertThat(progress).singleElement().satisfies(p -> {
            assertThat(p.saved()).isEqualTo(Money.inr("1500"));
            assertThat(p.requiredMonthly()).isEqualTo(Money.inr("1666.6667"));
            assertThat(p.stillToSaveThisMonth()).isEqualTo(Money.inr("1166.6667"));
        });
    }

    @Test
    void another_users_goal_is_not_found() {
        SavingsGoal goal = goal("6000", LocalDate.of(2026, 12, 31));
        GoalService service = serviceAt("2026-10-13T00:00:00Z");
        assertThatThrownBy(() -> service.get(OTHER_USER, goal.getId())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.contributions(OTHER_USER, goal.getId())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.update(OTHER_USER, goal.getId(),
                new UpdateGoal(0, "Mine now", Money.inr("1"), LocalDate.of(2027, 1, 1))))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void zero_and_future_contributions_are_rejected_before_anything_is_claimed() {
        GoalService service = serviceAt("2026-10-12T20:00:00Z"); // 13 Oct in India
        UUID goalId = UUID.randomUUID();
        assertThatThrownBy(() -> service.addContribution(USER, goalId, IdempotencyKey.of("k1"),
                new AddContribution(Money.inr("0.0000"), null, null))).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.addContribution(USER, goalId, IdempotencyKey.of("k2"),
                new AddContribution(Money.inr("100"), LocalDate.of(2026, 10, 14), null)))
                .isInstanceOf(DomainValidationException.class);
        verifyNoInteractions(idempotent);
    }

    @Test
    void a_contribution_dated_today_in_india_is_not_in_the_future() {
        // 2026-10-12T20:00Z is 13 Oct in India; 13 Oct passes validation and reaches the idempotent executor
        GoalService service = serviceAt("2026-10-12T20:00:00Z");
        service.addContribution(USER, UUID.randomUUID(), IdempotencyKey.of("k3"),
                new AddContribution(Money.inr("100"), LocalDate.of(2026, 10, 13), null));
        org.mockito.Mockito.verify(idempotent).execute(any(), any(), any(), any(), any(), any());
    }

    @Test
    void archiving_hides_the_goal_from_safe_to_spend_and_the_default_list() {
        SavingsGoal active = goal("6000", LocalDate.of(2026, 12, 31));
        SavingsGoal archived = goal("12000", LocalDate.of(2026, 12, 31), LocalDate.of(2026, 9, 30), "3000");
        when(goals.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        GoalService service = serviceAt("2026-10-13T00:00:00Z");

        GoalService.GoalView view = service.archive(USER, archived.getId(), 0L);

        assertThat(view.archived()).isTrue();
        assertThat(view.archivedAt()).isEqualTo(Instant.parse("2026-10-13T00:00:00Z"));
        assertThat(archived.isArchived()).isTrue();
        // The repository query for safe-to-spend and the default list returns active goals only.
        when(goals.findByUserIdAndArchivedAtIsNullOrderByTargetDateAscCreatedAtAsc(USER)).thenReturn(List.of(active));
        when(goals.findByUserIdOrderByTargetDateAscCreatedAtAsc(USER)).thenReturn(List.of(active, archived));

        // Only the active goal: required = 6,000 / 3 (Oct..Dec) = 2,000 held back this month.
        assertThat(service.progressAsOf(USER, LocalDate.of(2026, 10, 13))).singleElement()
                .satisfies(p -> assertThat(p.stillToSaveThisMonth()).isEqualTo(Money.inr("2000")));
        assertThat(service.list(USER)).extracting(GoalService.GoalView::id).containsExactly(active.getId());
        assertThat(service.list(USER, true)).extracting(GoalService.GoalView::id)
                .containsExactly(active.getId(), archived.getId());
        // Only the explicit includeArchived list reads archived goals.
        org.mockito.Mockito.verify(goals, org.mockito.Mockito.times(1))
                .findByUserIdOrderByTargetDateAscCreatedAtAsc(USER);
    }

    @Test
    void archiving_twice_is_a_no_op_and_an_archived_goal_cannot_be_edited() {
        SavingsGoal goal = goal("6000", LocalDate.of(2026, 12, 31));
        when(goals.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        GoalService service = serviceAt("2026-10-13T00:00:00Z");
        service.archive(USER, goal.getId(), null);

        GoalService later = serviceAt("2026-10-20T00:00:00Z");
        assertThat(later.archive(USER, goal.getId(), null).archivedAt())
                .isEqualTo(Instant.parse("2026-10-13T00:00:00Z"));
        org.mockito.Mockito.verify(goals, org.mockito.Mockito.times(1)).saveAndFlush(any());
        assertThatThrownBy(() -> later.update(USER, goal.getId(),
                new UpdateGoal(0, "Trip", Money.inr("7000"), LocalDate.of(2026, 12, 31))))
                .isInstanceOf(com.centsible.core.common.ConflictException.class);
    }

    @Test
    void archiving_checks_owner_and_version() {
        SavingsGoal goal = goal("6000", LocalDate.of(2026, 12, 31));
        GoalService service = serviceAt("2026-10-13T00:00:00Z");
        assertThatThrownBy(() -> service.archive(OTHER_USER, goal.getId(), null))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.archive(USER, goal.getId(), 7L))
                .isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);
        assertThat(goal.isArchived()).isFalse();
    }
}
