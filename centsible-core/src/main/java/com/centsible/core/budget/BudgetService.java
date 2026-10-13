package com.centsible.core.budget;

import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.ledger.TransactionLabels;
import com.centsible.core.money.Money;
import com.centsible.core.money.SupportedCurrencies;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Monthly category budgets and their progress. Every method is scoped to the requesting user. */
@Service
public class BudgetService {

    /** Caps the work of every budget list and safe-to-spend read for a month. */
    public static final int MAX_BUDGETS_PER_MONTH = 200;

    private final BudgetRepository budgets;
    private final LedgerReader ledger;
    private final Clock clock;

    public BudgetService(BudgetRepository budgets, LedgerReader ledger, Clock clock) {
        this.budgets = budgets;
        this.ledger = ledger;
        this.clock = clock;
    }

    public record CreateBudget(String category, YearMonth month, Money amount, boolean fixedCost) {
    }

    public record UpdateBudget(long expectedVersion, Money amount, boolean fixedCost) {
    }

    public record BudgetView(UUID id, String category, YearMonth month, boolean fixedCost, BudgetProgress progress,
                             long version) {
    }

    @Transactional
    public BudgetView create(UUID userId, CreateBudget command) {
        Objects.requireNonNull(userId, "userId");
        String category = TransactionLabels.category(command.category());
        if (category == null) {
            throw new DomainValidationException("Category is required.");
        }
        if (command.month() == null) {
            throw new DomainValidationException("Month is required.");
        }
        requireAmount(command.amount());
        if (budgets.existsForCategory(userId, command.month().atDay(1), category)) {
            throw new ConflictException("A budget for this category and month already exists.");
        }
        if (budgets.countByUserIdAndMonthStart(userId, command.month().atDay(1)) >= MAX_BUDGETS_PER_MONTH) {
            throw new DomainValidationException("A month can have at most " + MAX_BUDGETS_PER_MONTH + " budgets.");
        }
        Budget budget = new Budget(UUID.randomUUID(), userId, category, command.month(), command.amount(),
                command.fixedCost(), clock.instant().truncatedTo(ChronoUnit.MICROS));
        budgets.saveAndFlush(budget);
        return view(userId, budget);
    }

    @Transactional
    public BudgetView update(UUID userId, UUID budgetId, UpdateBudget command) {
        Budget budget = require(userId, budgetId);
        if (budget.getVersion() != command.expectedVersion()) {
            throw new ObjectOptimisticLockingFailureException(Budget.class, budgetId);
        }
        requireAmount(command.amount());
        if (!command.amount().currency().equals(budget.getCurrency())) {
            throw new DomainValidationException("Budget amount must stay in " + budget.getCurrency() + ".");
        }
        budget.change(command.amount(), command.fixedCost(), clock.instant().truncatedTo(ChronoUnit.MICROS));
        budgets.saveAndFlush(budget);
        return view(userId, budget);
    }

    @Transactional
    public void delete(UUID userId, UUID budgetId) {
        budgets.delete(require(userId, budgetId));
    }

    @Transactional(readOnly = true)
    public BudgetView get(UUID userId, UUID budgetId) {
        return view(userId, require(userId, budgetId));
    }

    /** All budgets of a month (the current India month when null) with progress. */
    @Transactional(readOnly = true)
    public List<BudgetView> list(UUID userId, YearMonth requestedMonth) {
        YearMonth month = requestedMonth != null ? requestedMonth
                : YearMonth.from(com.centsible.core.common.TimeZones.todayInIndia(clock));
        List<Budget> found = budgets.findByUserIdAndMonthStartOrderByCategoryAsc(userId, month.atDay(1));
        if (found.isEmpty()) {
            return List.of();
        }
        var expenses = ledger.liveExpenses(userId, month.atDay(1), month.atEndOfMonth());
        return found.stream().map(budget -> {
            Map<String, Money> spent = CategorySpending.byCategory(expenses, budget.getCurrency());
            return toView(budget, spent);
        }).toList();
    }

    private BudgetView view(UUID userId, Budget budget) {
        YearMonth month = budget.getMonth();
        Map<String, Money> spent = CategorySpending.byCategory(
                ledger.liveExpenses(userId, month.atDay(1), month.atEndOfMonth()), budget.getCurrency());
        return toView(budget, spent);
    }

    private static BudgetView toView(Budget budget, Map<String, Money> spentByCategory) {
        Money spent = spentByCategory.getOrDefault(CategorySpending.key(budget.getCategory()),
                Money.zero(budget.getCurrency()));
        return new BudgetView(budget.getId(), budget.getCategory(), budget.getMonth(), budget.isFixedCost(),
                BudgetProgress.of(budget.getAmount(), spent), budget.getVersion());
    }

    private Budget require(UUID userId, UUID budgetId) {
        Objects.requireNonNull(userId, "userId");
        return budgets.findByIdAndUserId(budgetId, userId).orElseThrow(() -> new NotFoundException("Budget"));
    }

    private static void requireAmount(Money amount) {
        if (amount == null || !amount.isPositive()) {
            throw new DomainValidationException("Budget amount must be positive.");
        }
        if (!SupportedCurrencies.isSupported(amount.currency())) {
            throw new DomainValidationException("Unsupported currency: " + amount.currency().getCurrencyCode() + ".");
        }
    }
}
