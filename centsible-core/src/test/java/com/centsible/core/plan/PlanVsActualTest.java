package com.centsible.core.plan;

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

class PlanVsActualTest {

    private static TransactionView expense(String amount, String category) {
        return new TransactionView(UUID.randomUUID(), TransactionKind.EXPENSE, UUID.randomUUID(), null,
                Money.inr(amount), LocalDate.of(2026, 10, 5), "x", category, List.of(), List.of(), null, null,
                Instant.EPOCH, Instant.EPOCH, 0);
    }

    @Test
    void compares_expense_lines_and_reports_unplanned_spending() {
        List<PlanLine> lines = List.of(
                new PlanLine(PlanLine.Kind.INCOME, "Salary", Money.inr("100000")),
                new PlanLine(PlanLine.Kind.EXPENSE, "Rent", Money.inr("25000")),
                new PlanLine(PlanLine.Kind.EXPENSE, "Food", Money.inr("8000")),
                new PlanLine(PlanLine.Kind.EXPENSE, "food", Money.inr("2000")),
                new PlanLine(PlanLine.Kind.SAVING, "Fund", Money.inr("15000")));
        List<TransactionView> spent = List.of(expense("25000", "Rent"), expense("10500.50", "FOOD"),
                expense("1999.99", "Shopping"), expense("100", null));

        PlanVsActual.Result r = PlanVsActual.compare(UUID.randomUUID(), YearMonth.of(2026, 10),
                MonthlyPlan.Status.APPROVED, lines, spent, Money.INR);

        assertThat(r.expenseLines()).containsExactly(
                new PlanVsActual.Line("Rent", Money.inr("25000"), Money.inr("25000"), Money.zeroInr(), false),
                new PlanVsActual.Line("Food", Money.inr("10000"), Money.inr("10500.50"), Money.inr("-500.50"), true));
        assertThat(r.plannedExpense()).isEqualTo(Money.inr("35000"));
        assertThat(r.actualOnPlanned()).isEqualTo(Money.inr("35500.50"));
        assertThat(r.totalActualSpending()).isEqualTo(Money.inr("37600.49"));
        assertThat(r.unplannedSpending()).isEqualTo(Money.inr("2099.99"));
        assertThat(r.totals().net()).isEqualTo(Money.inr("50000"));
    }
}
