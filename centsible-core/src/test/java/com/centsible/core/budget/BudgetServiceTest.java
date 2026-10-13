package com.centsible.core.budget;

import com.centsible.core.budget.BudgetProgress.Alert;
import com.centsible.core.budget.BudgetService.BudgetView;
import com.centsible.core.budget.BudgetService.CreateBudget;
import com.centsible.core.budget.BudgetService.UpdateBudget;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.ledger.SplitLine;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link BudgetService} with the repository and ledger reader mocked (no Docker here; PlanningIT covers Postgres).
 * Reversed expenses are excluded inside {@link LedgerReader#liveExpenses}'s query and so are only testable in the IT.
 */
class BudgetServiceTest {

    private static final UUID USER = new UUID(1, 1);
    private static final UUID OTHER_USER = new UUID(1, 2);

    private final BudgetRepository budgets = mock(BudgetRepository.class);
    private final LedgerReader ledger = mock(LedgerReader.class);

    private BudgetService serviceAt(String instant) {
        return new BudgetService(budgets, ledger, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    private static Budget budget(String category, YearMonth month, String amount) {
        return new Budget(UUID.randomUUID(), USER, category, month, Money.inr(amount), false, Instant.EPOCH);
    }

    private static TransactionView expense(String amount, LocalDate date, String category, List<SplitLine> splits) {
        return new TransactionView(UUID.randomUUID(), TransactionKind.EXPENSE, UUID.randomUUID(), null,
                Money.inr(amount), date, "x", category, List.of(), splits, null, null, Instant.EPOCH, Instant.EPOCH, 0);
    }

    /**
     * 2026-10-31T18:00Z is 23:30 on 31 Oct in India: the default month is still October, and an expense dated 31 Oct
     * counts towards October's budget. 4,000 + 2,000 (split share) + 2,000 = 8,000 of 10,000 = exactly 80%.
     */
    @Test
    void default_month_is_the_india_month_at_2330_ist_on_the_last_day() {
        Budget groceries = budget("Groceries", YearMonth.of(2026, 10), "10000");
        when(budgets.findByUserIdAndMonthStartOrderByCategoryAsc(USER, LocalDate.of(2026, 10, 1)))
                .thenReturn(List.of(groceries));
        when(ledger.liveExpenses(USER, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31))).thenReturn(List.of(
                expense("4000", LocalDate.of(2026, 10, 1), "GROCERIES", List.of()),
                expense("3000", LocalDate.of(2026, 10, 15), "Shopping", List.of(
                        new SplitLine(Money.inr("2000"), "groceries", null),
                        new SplitLine(Money.inr("1000"), "Clothes", null))),
                expense("2000", LocalDate.of(2026, 10, 31), " Groceries ", List.of())));

        List<BudgetView> views = serviceAt("2026-10-31T18:00:00Z").list(USER, null);

        assertThat(views).singleElement().satisfies(view -> {
            assertThat(view.month()).isEqualTo(YearMonth.of(2026, 10));
            assertThat(view.progress().spent()).isEqualTo(Money.inr("8000"));
            assertThat(view.progress().percentUsed()).isEqualByComparingTo("80.00");
            assertThat(view.progress().alert()).isEqualTo(Alert.NEAR_LIMIT);
        });
    }

    @Test
    void default_month_rolls_over_at_midnight_ist_not_utc() {
        // 2026-10-31T18:30Z is 00:00 on 1 Nov in India (still 31 Oct in UTC)
        when(budgets.findByUserIdAndMonthStartOrderByCategoryAsc(USER, LocalDate.of(2026, 11, 1)))
                .thenReturn(List.of(budget("Rent", YearMonth.of(2026, 11), "25000")));
        when(ledger.liveExpenses(any(), any(), any())).thenReturn(List.of());

        List<BudgetView> views = serviceAt("2026-10-31T18:30:00Z").list(USER, null);

        assertThat(views).singleElement().satisfies(view -> assertThat(view.month()).isEqualTo(YearMonth.of(2026, 11)));
        verify(ledger).liveExpenses(USER, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
    }

    @Test
    void leap_february_reads_expenses_through_the_29th() {
        when(budgets.findByUserIdAndMonthStartOrderByCategoryAsc(USER, LocalDate.of(2028, 2, 1)))
                .thenReturn(List.of(budget("Rent", YearMonth.of(2028, 2), "25000")));
        when(ledger.liveExpenses(any(), any(), any())).thenReturn(List.of());

        serviceAt("2026-10-13T00:00:00Z").list(USER, YearMonth.of(2028, 2));

        verify(ledger).liveExpenses(USER, LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29));
    }

    @Test
    void a_month_without_budgets_does_not_read_the_ledger() {
        when(budgets.findByUserIdAndMonthStartOrderByCategoryAsc(any(), any())).thenReturn(List.of());
        assertThat(serviceAt("2026-10-13T00:00:00Z").list(USER, YearMonth.of(2026, 10))).isEmpty();
        verify(ledger, never()).liveExpenses(any(), any(), any());
    }

    @Test
    void another_users_budget_is_not_found_for_read_update_and_delete() {
        UUID id = UUID.randomUUID();
        when(budgets.findByIdAndUserId(id, OTHER_USER)).thenReturn(Optional.empty());
        BudgetService service = serviceAt("2026-10-13T00:00:00Z");

        assertThatThrownBy(() -> service.get(OTHER_USER, id)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.update(OTHER_USER, id, new UpdateBudget(0, Money.inr("1"), false)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.delete(OTHER_USER, id)).isInstanceOf(NotFoundException.class);
        verify(budgets, never()).delete(any());
        verify(budgets, never()).saveAndFlush(any());
    }

    @Test
    void stale_version_and_currency_change_are_rejected_on_update() {
        Budget food = budget("Food", YearMonth.of(2026, 10), "8000");
        when(budgets.findByIdAndUserId(food.getId(), USER)).thenReturn(Optional.of(food));
        BudgetService service = serviceAt("2026-10-13T00:00:00Z");

        assertThatThrownBy(() -> service.update(USER, food.getId(), new UpdateBudget(1, Money.inr("9000"), false)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> service.update(USER, food.getId(),
                new UpdateBudget(0, Money.of("9000", Currency.getInstance("USD")), false)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.update(USER, food.getId(), new UpdateBudget(0, Money.inr("0"), false)))
                .isInstanceOf(DomainValidationException.class);
        verify(budgets, never()).saveAndFlush(any());
    }

    @Test
    void a_second_budget_for_the_same_category_and_month_is_a_conflict() {
        when(budgets.existsForCategory(USER, LocalDate.of(2026, 10, 1), "groceries")).thenReturn(true);
        BudgetService service = serviceAt("2026-10-13T00:00:00Z");
        assertThatThrownBy(() -> service.create(USER,
                new CreateBudget(" groceries ", YearMonth.of(2026, 10), Money.inr("5000"), false)))
                .isInstanceOf(ConflictException.class);
        verify(budgets, never()).saveAndFlush(any());
    }
}
