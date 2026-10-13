package com.centsible.core.safespend;

import com.centsible.core.budget.BudgetService;
import com.centsible.core.budget.BudgetService.BudgetView;
import com.centsible.core.common.TimeZones;
import com.centsible.core.goal.GoalCalculator.GoalProgress;
import com.centsible.core.goal.GoalService;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.loan.LoanService;
import com.centsible.core.mab.MabService;
import com.centsible.core.mab.MabService.MabView;
import com.centsible.core.money.Money;
import com.centsible.core.safespend.SafeToSpendCalculator.Inputs;
import com.centsible.core.safespend.SafeToSpendCalculator.Result;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Currency;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Gathers the safe-to-spend inputs for today (India), in INR:
 *
 * <ul>
 *   <li><b>availableBalance</b>: balances (entries dated up to today) of the user's BANK, CASH and WALLET accounts.
 *       Cards are left out: a card balance is money owed, not money available.</li>
 *   <li><b>upcomingEmis</b>: EMIs due from today to the end of the month with no matching debit yet.</li>
 *   <li><b>mabReserve</b>: for each included account with an MAB requirement, the required daily balance for the
 *       remaining days (the balance must not drop below it), zero when the MAB is already secured.</li>
 *   <li><b>remainingFixedCosts</b>: for this month's budgets marked fixed cost, the unspent part (never negative).</li>
 *   <li><b>savingsGoal</b>: for each goal, what is still to be saved this month.</li>
 * </ul>
 */
@Service
public class SafeToSpendService {

    private static final Set<AccountType> SPENDABLE = EnumSet.of(AccountType.BANK, AccountType.CASH, AccountType.WALLET);
    private static final Currency CURRENCY = Money.INR;

    private final LedgerReader ledger;
    private final LoanService loans;
    private final MabService mab;
    private final BudgetService budgets;
    private final GoalService goals;
    private final Clock clock;

    public SafeToSpendService(LedgerReader ledger, LoanService loans, MabService mab, BudgetService budgets,
                              GoalService goals, Clock clock) {
        this.ledger = ledger;
        this.loans = loans;
        this.mab = mab;
        this.budgets = budgets;
        this.goals = goals;
        this.clock = clock;
    }

    /** @param includedAccounts the accounts whose balances make up {@code availableBalance} */
    public record SafeToSpendView(Result result, List<UUID> includedAccounts) {
    }

    @Transactional(readOnly = true)
    public SafeToSpendView today(UUID userId) {
        LocalDate today = TimeZones.todayInIndia(clock);
        Money zero = Money.zero(CURRENCY);

        Money available = zero;
        Set<UUID> included = new LinkedHashSet<>();
        for (AccountView account : ledger.accountsAsOf(userId, today)) {
            if (SPENDABLE.contains(account.type()) && account.currency().equals(CURRENCY) && account.balanceAvailable()) {
                available = available.plus(account.balance());
                included.add(account.id());
            }
        }

        Money emis = loans.upcomingUnpaidThisMonth(userId, today, CURRENCY);

        Money mabReserve = zero;
        for (MabView view : mab.currentStatuses(userId, today)) {
            Money required = view.result().requiredDailyBalance();
            if (included.contains(view.accountId()) && required != null && required.currency().equals(CURRENCY)) {
                mabReserve = mabReserve.plus(required);
            }
        }

        Money fixedCosts = zero;
        for (BudgetView budget : budgets.list(userId, YearMonth.from(today))) {
            Money remaining = budget.progress().remaining();
            if (budget.fixedCost() && remaining.currency().equals(CURRENCY) && remaining.isPositive()) {
                fixedCosts = fixedCosts.plus(remaining);
            }
        }

        Money goalAmount = zero;
        for (GoalProgress progress : goals.progressAsOf(userId, today)) {
            if (progress.stillToSaveThisMonth().currency().equals(CURRENCY)) {
                goalAmount = goalAmount.plus(progress.stillToSaveThisMonth());
            }
        }

        Result result = SafeToSpendCalculator.compute(today,
                new Inputs(available, emis, mabReserve, fixedCosts, goalAmount));
        return new SafeToSpendView(result, List.copyOf(included));
    }
}
