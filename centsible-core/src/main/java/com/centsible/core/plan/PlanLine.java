package com.centsible.core.plan;

import com.centsible.core.money.Money;

import java.util.Currency;
import java.util.List;

/** One planned amount for a category. */
public record PlanLine(Kind kind, String category, Money amount) {

    public enum Kind {
        INCOME, EXPENSE, SAVING
    }

    /**
     * Totals of a plan: {@code net = income - expense - saving}. Negative net means the plan spends and saves more
     * than it earns; it is reported as is.
     */
    public record Totals(Money income, Money expense, Money saving, Money net) {

        public static Totals of(List<PlanLine> lines, Currency currency) {
            Money income = Money.zero(currency);
            Money expense = Money.zero(currency);
            Money saving = Money.zero(currency);
            for (PlanLine line : lines) {
                switch (line.kind()) {
                    case INCOME -> income = income.plus(line.amount());
                    case EXPENSE -> expense = expense.plus(line.amount());
                    case SAVING -> saving = saving.plus(line.amount());
                }
            }
            return new Totals(income, expense, saving, income.minus(expense).minus(saving));
        }
    }
}
