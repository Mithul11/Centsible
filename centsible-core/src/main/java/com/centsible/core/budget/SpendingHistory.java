package com.centsible.core.budget;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.ledger.SplitLine;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Spending per month and category from live expenses, in one currency.
 *
 * <pre>
 *   total(month)            = sum of every expense dated in the month (categorised or not)
 *   category(month, c)      = sum of expense amounts (or split lines) whose category is c, case-insensitive
 *   uncategorised(month)    = total(month) - sum over c of category(month, c)
 * </pre>
 *
 * A category is shown with the spelling of its first occurrence. Categories are sorted by amount, largest first,
 * then by name. Months without expenses are still listed, with zero totals. Other currencies are left out.
 */
public final class SpendingHistory {

    private SpendingHistory() {
    }

    public record CategoryAmount(String category, Money amount) {
    }

    public record MonthSpending(YearMonth month, Money total, Money uncategorised, List<CategoryAmount> categories) {
    }

    public static List<MonthSpending> of(List<TransactionView> expenses, YearMonth first, YearMonth last,
                                         Currency currency) {
        Objects.requireNonNull(expenses, "expenses");
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(last, "last");
        Objects.requireNonNull(currency, "currency");
        if (first.isAfter(last)) {
            throw new DomainValidationException("first month must not be after last month.");
        }
        Map<YearMonth, List<TransactionView>> byMonth = new LinkedHashMap<>();
        for (YearMonth m = first; !m.isAfter(last); m = m.plusMonths(1)) {
            byMonth.put(m, new ArrayList<>());
        }
        for (TransactionView expense : expenses) {
            List<TransactionView> bucket = byMonth.get(YearMonth.from(expense.date()));
            if (bucket != null && expense.amount().currency().equals(currency)) {
                bucket.add(expense);
            }
        }
        List<MonthSpending> result = new ArrayList<>(byMonth.size());
        byMonth.forEach((month, monthExpenses) -> result.add(month(month, monthExpenses, currency)));
        return List.copyOf(result);
    }

    private static MonthSpending month(YearMonth month, List<TransactionView> expenses, Currency currency) {
        Money total = Money.sum(expenses.stream().map(TransactionView::amount).toList(), currency);
        Map<String, Money> byKey = CategorySpending.byCategory(expenses, currency);
        Map<String, String> labels = new LinkedHashMap<>();
        for (TransactionView expense : expenses) {
            if (expense.splits() != null && !expense.splits().isEmpty()) {
                for (SplitLine split : expense.splits()) {
                    label(labels, split.category());
                }
            } else {
                label(labels, expense.category());
            }
        }
        List<CategoryAmount> categories = byKey.entrySet().stream()
                .map(e -> new CategoryAmount(labels.getOrDefault(e.getKey(), e.getKey()), e.getValue()))
                .sorted(Comparator.comparing(CategoryAmount::amount).reversed()
                        .thenComparing(CategoryAmount::category))
                .toList();
        Money categorised = Money.sum(categories.stream().map(CategoryAmount::amount).toList(), currency);
        return new MonthSpending(month, total, total.minus(categorised), categories);
    }

    private static void label(Map<String, String> labels, String category) {
        String key = CategorySpending.key(category);
        if (key != null && !key.isEmpty()) {
            labels.putIfAbsent(key, category.strip());
        }
    }
}
