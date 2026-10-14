package com.centsible.core.budget;

import com.centsible.core.budget.SpendingHistory.CategoryAmount;
import com.centsible.core.budget.SpendingHistory.MonthSpending;
import com.centsible.core.ledger.SplitLine;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SpendingHistoryTest {

    static TransactionView expense(String date, String amount, String category, List<SplitLine> splits) {
        return new TransactionView(UUID.randomUUID(), TransactionKind.EXPENSE, UUID.randomUUID(), null,
                Money.inr(amount), LocalDate.parse(date), "x", category, List.of(), splits, null, null,
                Instant.EPOCH, Instant.EPOCH, 0);
    }

    @Test
    void totals_per_month_and_category_with_splits_and_uncategorised() {
        List<TransactionView> expenses = List.of(
                expense("2026-08-03", "1200.50", "Groceries", List.of()),
                expense("2026-08-20", "300.25", "groceries", List.of()),
                expense("2026-08-21", "99.99", null, List.of()),
                expense("2026-10-02", "1000", null, List.of(
                        new SplitLine(Money.inr("600"), "Food", null), new SplitLine(Money.inr("400"), "Travel", null))));

        List<MonthSpending> months = SpendingHistory.of(expenses, YearMonth.of(2026, 8), YearMonth.of(2026, 10),
                Money.INR);

        assertThat(months).extracting(MonthSpending::month)
                .containsExactly(YearMonth.of(2026, 8), YearMonth.of(2026, 9), YearMonth.of(2026, 10));
        assertThat(months.get(0).total()).isEqualTo(Money.inr("1600.74"));
        assertThat(months.get(0).uncategorised()).isEqualTo(Money.inr("99.99"));
        assertThat(months.get(0).categories()).containsExactly(new CategoryAmount("Groceries", Money.inr("1500.75")));
        assertThat(months.get(1).total()).isEqualTo(Money.zeroInr());
        assertThat(months.get(1).categories()).isEmpty();
        assertThat(months.get(2).categories()).containsExactly(
                new CategoryAmount("Food", Money.inr("600")), new CategoryAmount("Travel", Money.inr("400")));
        assertThat(months.get(2).uncategorised()).isEqualTo(Money.zeroInr());
    }
}
