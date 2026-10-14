package com.centsible.core.plan;

import com.centsible.core.budget.CategorySpending;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A monthly plan's EXPENSE lines against the month's actual spending (live expenses, plan currency):
 *
 * <pre>
 *   planned(c)          = sum of the plan's EXPENSE lines for category c (case-insensitive)
 *   actual(c)           = spending in category c (split lines count under their own category)
 *   remaining(c)        = planned(c) - actual(c)              (negative when over plan; never clamped)
 *   plannedExpense      = sum of planned(c)
 *   actualOnPlanned     = sum of actual(c) over planned categories
 *   totalActualSpending = every expense of the month in the plan currency (categorised or not)
 *   unplannedSpending   = totalActualSpending - actualOnPlanned
 * </pre>
 *
 * INCOME and SAVING lines are reported through {@code totals} (planned only): the ledger has no category-level
 * actuals for them yet.
 */
public final class PlanVsActual {

    private PlanVsActual() {
    }

    public record Line(String category, Money planned, Money actual, Money remaining, boolean overPlan) {
    }

    public record Result(UUID planId, YearMonth month, MonthlyPlan.Status planStatus, List<Line> expenseLines,
                         PlanLine.Totals totals, Money plannedExpense, Money actualOnPlanned,
                         Money totalActualSpending, Money unplannedSpending) {
    }

    public static Result compare(UUID planId, YearMonth month, MonthlyPlan.Status status, List<PlanLine> lines,
                                 List<TransactionView> monthExpenses, Currency currency) {
        Objects.requireNonNull(lines, "lines");
        Objects.requireNonNull(monthExpenses, "monthExpenses");
        Map<String, Money> plannedByKey = new LinkedHashMap<>();
        Map<String, String> labels = new HashMap<>();
        for (PlanLine line : lines) {
            if (line.kind() == PlanLine.Kind.EXPENSE && line.amount().currency().equals(currency)) {
                String key = CategorySpending.key(line.category());
                plannedByKey.merge(key, line.amount(), Money::plus);
                labels.putIfAbsent(key, line.category());
            }
        }
        List<TransactionView> sameCurrency = monthExpenses.stream()
                .filter(expense -> expense.amount().currency().equals(currency))
                .toList();
        Map<String, Money> actualByKey = CategorySpending.byCategory(sameCurrency, currency);
        Money zero = Money.zero(currency);

        List<Line> result = new ArrayList<>(plannedByKey.size());
        Money plannedTotal = zero;
        Money actualOnPlanned = zero;
        for (Map.Entry<String, Money> entry : plannedByKey.entrySet()) {
            Money planned = entry.getValue();
            Money actual = actualByKey.getOrDefault(entry.getKey(), zero);
            Money remaining = planned.minus(actual);
            result.add(new Line(labels.get(entry.getKey()), planned, actual, remaining, remaining.isNegative()));
            plannedTotal = plannedTotal.plus(planned);
            actualOnPlanned = actualOnPlanned.plus(actual);
        }
        Money totalActual = Money.sum(sameCurrency.stream().map(TransactionView::amount).toList(), currency);
        return new Result(planId, month, status, List.copyOf(result), PlanLine.Totals.of(lines, currency),
                plannedTotal, actualOnPlanned, totalActual, totalActual.minus(actualOnPlanned));
    }
}
