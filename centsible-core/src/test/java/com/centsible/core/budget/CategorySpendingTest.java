package com.centsible.core.budget;

import com.centsible.core.ledger.SplitLine;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import com.centsible.core.plan.PlanLine;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CategorySpendingTest {

    private static TransactionView expense(String amount, String category, List<SplitLine> splits) {
        return expense(Money.inr(amount), category, splits);
    }

    private static TransactionView expense(Money amount, String category, List<SplitLine> splits) {
        return new TransactionView(UUID.randomUUID(), TransactionKind.EXPENSE, UUID.randomUUID(), null, amount,
                LocalDate.of(2026, 10, 1), "x", category, List.of(), splits, null, null, Instant.EPOCH, Instant.EPOCH, 0);
    }

    @Test
    void sums_by_case_insensitive_category_and_honours_splits() {
        List<TransactionView> expenses = List.of(
                expense("1200.50", "Groceries", List.of()),
                expense("99.5", " groceries ", List.of()),
                // 1,000 split: 600 groceries + 400 household; the parent category is ignored
                expense("1000", "Shopping", List.of(new SplitLine(Money.inr("600"), "Groceries", null),
                        new SplitLine(Money.inr("400"), "Household", null))),
                expense("50", null, List.of()),
                expense(Money.of("10", Currency.getInstance("USD")), "Groceries", List.of()));

        Map<String, Money> totals = CategorySpending.byCategory(expenses, Money.INR);

        // 1,200.50 + 99.50 + 600 = 1,900.00
        assertThat(totals).containsOnlyKeys("groceries", "household");
        assertThat(totals.get("groceries")).isEqualTo(Money.inr("1900"));
        assertThat(totals.get("household")).isEqualTo(Money.inr("400"));
    }

    @Test
    void plan_totals_net_is_income_minus_expense_minus_saving() {
        // 1,00,000 - (25,000 + 12,345.67) - 20,000 = 42,654.33
        PlanLine.Totals totals = PlanLine.Totals.of(List.of(
                new PlanLine(PlanLine.Kind.INCOME, "Salary", Money.inr("100000")),
                new PlanLine(PlanLine.Kind.EXPENSE, "Rent", Money.inr("25000")),
                new PlanLine(PlanLine.Kind.EXPENSE, "Food", Money.inr("12345.67")),
                new PlanLine(PlanLine.Kind.SAVING, "Goal", Money.inr("20000.0"))), Money.INR);
        assertThat(totals.income()).isEqualTo(Money.inr("100000"));
        assertThat(totals.expense()).isEqualTo(Money.inr("37345.67"));
        assertThat(totals.saving()).isEqualTo(Money.inr("20000"));
        assertThat(totals.net()).isEqualTo(Money.inr("42654.33"));
    }
}
