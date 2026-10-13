package com.centsible.core.budget;

import com.centsible.core.ledger.SplitLine;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;

import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Spending per category from live expenses. A split expense counts each split line under its own category; an
 * unsplit one counts its whole amount under the transaction's category. Uncategorised amounts and other currencies
 * are left out. Category keys are lower-cased so "Groceries" and "groceries" are one budget.
 */
public final class CategorySpending {

    private CategorySpending() {
    }

    public static Map<String, Money> byCategory(List<TransactionView> expenses, Currency currency) {
        Map<String, Money> totals = new HashMap<>();
        for (TransactionView expense : expenses) {
            if (!expense.amount().currency().equals(currency)) {
                continue;
            }
            if (expense.splits() != null && !expense.splits().isEmpty()) {
                for (SplitLine split : expense.splits()) {
                    add(totals, split.category(), split.amount());
                }
            } else {
                add(totals, expense.category(), expense.amount());
            }
        }
        return totals;
    }

    public static String key(String category) {
        return category == null ? null : category.strip().toLowerCase(Locale.ROOT);
    }

    private static void add(Map<String, Money> totals, String category, Money amount) {
        String key = key(category);
        if (key == null || key.isEmpty()) {
            return;
        }
        totals.merge(key, amount, Money::plus);
    }
}
