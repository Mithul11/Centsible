package com.centsible.core.budget;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Progress of one category budget for one month.
 *
 * <pre>
 *   remaining   = budgeted - spent                 (negative when over budget; never clamped)
 *   percentUsed = spent * 100 / budgeted           (2 decimal places, HALF_EVEN; for display)
 * </pre>
 *
 * The alert is decided on the <em>exact</em> ratio, not the rounded percentage: {@code spent * 100 >= budgeted * 80}
 * is {@link Alert#NEAR_LIMIT}, {@code spent >= budgeted} is {@link Alert#LIMIT_REACHED}. So 7,999.99 of 10,000
 * shows 80.00% (rounded) but raises no alert, while 8,000.00 does.
 */
public record BudgetProgress(Money budgeted, Money spent, Money remaining, BigDecimal percentUsed, Alert alert) {

    public static final BigDecimal NEAR_LIMIT_PERCENT = BigDecimal.valueOf(80);
    public static final BigDecimal LIMIT_PERCENT = BigDecimal.valueOf(100);
    public static final int PERCENT_SCALE = 2;
    public static final RoundingMode ROUNDING = Money.CALCULATION_ROUNDING;

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public enum Alert {
        NONE, NEAR_LIMIT, LIMIT_REACHED
    }

    public static BudgetProgress of(Money budgeted, Money spent) {
        Objects.requireNonNull(budgeted, "budgeted");
        Objects.requireNonNull(spent, "spent");
        if (!budgeted.isPositive()) {
            throw new DomainValidationException("Budget amount must be positive.");
        }
        BigDecimal spentTimesHundred = spent.toBigDecimal().multiply(HUNDRED);
        BigDecimal budget = budgeted.toBigDecimal();
        BigDecimal percent = spentTimesHundred.divide(budget, PERCENT_SCALE, ROUNDING);
        Alert alert;
        if (spentTimesHundred.compareTo(budget.multiply(LIMIT_PERCENT)) >= 0) {
            alert = Alert.LIMIT_REACHED;
        } else if (spentTimesHundred.compareTo(budget.multiply(NEAR_LIMIT_PERCENT)) >= 0) {
            alert = Alert.NEAR_LIMIT;
        } else {
            alert = Alert.NONE;
        }
        return new BudgetProgress(budgeted, spent, budgeted.minus(spent), percent, alert);
    }

    public boolean overBudget() {
        return remaining.isNegative();
    }
}
