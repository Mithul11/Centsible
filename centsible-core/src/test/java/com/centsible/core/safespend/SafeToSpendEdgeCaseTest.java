package com.centsible.core.safespend;

import com.centsible.core.budget.BudgetProgress;
import com.centsible.core.budget.BudgetService;
import com.centsible.core.budget.BudgetService.BudgetView;
import com.centsible.core.goal.GoalCalculator;
import com.centsible.core.goal.GoalService;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.loan.LoanService;
import com.centsible.core.mab.MabCalculator;
import com.centsible.core.mab.MabService;
import com.centsible.core.mab.MabService.MabView;
import com.centsible.core.money.Money;
import com.centsible.core.safespend.SafeToSpendCalculator.Inputs;
import com.centsible.core.safespend.SafeToSpendCalculator.Result;
import com.centsible.core.safespend.SafeToSpendCalculator.Status;
import com.centsible.core.safespend.SafeToSpendService.SafeToSpendView;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SafeToSpendEdgeCaseTest {

    private static final Currency USD = Currency.getInstance("USD");
    private static final UUID USER = new UUID(1, 1);

    private static Money inr(String amount) {
        return Money.inr(amount);
    }

    // ------------------------------------------------------------------ calculator

    @Test
    void last_day_of_a_31_day_month_spreads_over_one_day() {
        // 10,000 - 2,000 - 1,000 - 500 - 250 = 6,250 for the one remaining day
        Result result = SafeToSpendCalculator.compute(LocalDate.of(2026, 10, 31),
                new Inputs(inr("10000"), inr("2000"), inr("1000"), inr("500"), inr("250")));
        assertThat(result.daysRemaining()).isEqualTo(1);
        assertThat(result.perDay()).isEqualTo(inr("6250"));
        assertThat(result.status()).isEqualTo(Status.OK);
    }

    @Test
    void last_day_of_leap_february() {
        Result result = SafeToSpendCalculator.compute(LocalDate.of(2028, 2, 29),
                new Inputs(inr("100"), inr("0"), inr("0"), inr("0"), inr("0")));
        assertThat(result.daysRemaining()).isEqualTo(1);
        assertThat(result.perDay()).isEqualTo(inr("100"));
    }

    @Test
    void deductions_exactly_equal_to_the_balance_give_zero() {
        // 10,000 - 4,000 - 3,000 - 2,000 - 1,000 = 0
        Result result = SafeToSpendCalculator.compute(LocalDate.of(2026, 10, 13),
                new Inputs(inr("10000.00"), inr("4000"), inr("3000"), inr("2000"), inr("1000")));
        assertThat(result.status()).isEqualTo(Status.ZERO);
        assertThat(result.perDay().isZero()).isTrue();
        assertThat(result.shortfall()).isFalse();
    }

    /**
     * 1 Jan 2026, 31 days left. 20,000 - 15,000 (EMIs) - 10,000 (MAB) - 6,000 (fixed costs) - 0 = -11,000.
     * perDay = -11,000 / 31 = -354.83870967... -> -354.8387.
     */
    @Test
    void shortfall_on_the_first_of_a_31_day_month() {
        Result result = SafeToSpendCalculator.compute(LocalDate.of(2026, 1, 1),
                new Inputs(inr("20000"), inr("15000"), inr("10000"), inr("6000"), inr("0")));
        assertThat(result.daysRemaining()).isEqualTo(31);
        assertThat(result.spendableThisMonth()).isEqualTo(inr("-11000"));
        assertThat(result.perDay()).isEqualTo(inr("-354.8387"));
        assertThat(result.status()).isEqualTo(Status.SHORTFALL);
    }

    @Test
    void per_day_rounds_half_even() {
        // 29 Sep 2026: 2 days. 1.0001 / 2 = 0.50005 -> 0.5000; 1.0003 / 2 = 0.50015 -> 0.5002
        LocalDate today = LocalDate.of(2026, 9, 29);
        assertThat(SafeToSpendCalculator.compute(today, new Inputs(inr("1.0001"), inr("0"), inr("0"), inr("0"),
                inr("0"))).perDay()).isEqualTo(inr("0.5000"));
        assertThat(SafeToSpendCalculator.compute(today, new Inputs(inr("1.0003"), inr("0"), inr("0"), inr("0"),
                inr("0"))).perDay()).isEqualTo(inr("0.5002"));
    }

    // ------------------------------------------------------------------ service

    private final LedgerReader ledger = mock(LedgerReader.class);
    private final LoanService loans = mock(LoanService.class);
    private final MabService mab = mock(MabService.class);
    private final BudgetService budgets = mock(BudgetService.class);
    private final GoalService goals = mock(GoalService.class);

    private SafeToSpendService serviceAt(String instant) {
        return new SafeToSpendService(ledger, loans, mab, budgets, goals,
                Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    private static AccountView account(UUID id, AccountType type, Money balance) {
        return new AccountView(id, type.name(), type, balance == null ? Money.INR : balance.currency(), balance,
                Instant.EPOCH, 0);
    }

    /**
     * Today 31 Oct 2026 in India (2026-10-31T00:00Z = 05:30 IST): 1 day left.
     * Included: INR bank 30,000 + INR wallet 1,000 = 31,000. Excluded: a USD bank account, a card, the EXTERNAL system account,
     * and an INR bank account whose derived balance is out of range (balance unavailable).
     * EMIs: 0 (the loan service reports nothing unpaid, e.g. this month's EMI already matched).
     * MAB: the INR bank is already secured -> 0; the USD account's requirement is ignored (not included).
     * Fixed costs: INR rent 0 left of 20,000 (spent in full) -> 0; overspent INR utilities -> 0 (never negative);
     *   USD fixed budget ignored; INR fixed internet 999 unspent -> 999.
     * Goals: INR 2,000 still to save this month; USD goal ignored.
     * spendable = 31,000 - 0 - 0 - 999 - 2,000 = 28,001; perDay = 28,001.
     */
    @Test
    void only_inr_spendable_accounts_and_inr_obligations_count() {
        LocalDate today = LocalDate.of(2026, 10, 31);
        UUID bank = new UUID(4, 1);
        UUID usdBank = new UUID(4, 2);
        when(ledger.accountsAsOf(USER, today)).thenReturn(List.of(
                account(bank, AccountType.BANK, inr("30000")),
                account(new UUID(4, 3), AccountType.WALLET, inr("1000")),
                account(usdBank, AccountType.BANK, Money.of("5000", USD)),
                account(new UUID(4, 4), AccountType.CARD, inr("-20000")),
                account(new UUID(4, 5), AccountType.EXTERNAL, inr("-400000")),
                account(new UUID(4, 6), AccountType.BANK, null)));
        when(loans.upcomingUnpaidThisMonth(USER, today, Money.INR)).thenReturn(Money.zeroInr());
        MabCalculator.MabResult secured = MabCalculator.compute(YearMonth.of(2026, 10), today, inr("30000"), Map.of(),
                inr("10000"));
        MabCalculator.MabResult usdNeeds = MabCalculator.compute(YearMonth.of(2026, 10), today,
                Money.of("0", USD), Map.of(), Money.of("1000", USD));
        when(mab.currentStatuses(USER, today)).thenReturn(List.of(
                new MabView(bank, "bank", secured), new MabView(usdBank, "usd", usdNeeds)));
        when(budgets.list(USER, YearMonth.of(2026, 10))).thenReturn(List.of(
                new BudgetView(UUID.randomUUID(), "Rent", YearMonth.of(2026, 10), true,
                        BudgetProgress.of(inr("20000"), inr("20000")), 0),
                new BudgetView(UUID.randomUUID(), "Utilities", YearMonth.of(2026, 10), true,
                        BudgetProgress.of(inr("3000"), inr("3500.50")), 0),
                new BudgetView(UUID.randomUUID(), "Hosting", YearMonth.of(2026, 10), true,
                        BudgetProgress.of(Money.of("50", USD), Money.of("0", USD)), 0),
                new BudgetView(UUID.randomUUID(), "Internet", YearMonth.of(2026, 10), true,
                        BudgetProgress.of(inr("999"), inr("0")), 0)));
        when(goals.progressAsOf(USER, today)).thenReturn(List.of(
                GoalCalculator.compute(inr("2000"), LocalDate.of(2026, 10, 31), inr("0"), inr("0"), today),
                GoalCalculator.compute(Money.of("900", USD), LocalDate.of(2026, 10, 31), Money.of("0", USD),
                        Money.of("0", USD), today)));

        SafeToSpendView view = serviceAt("2026-10-31T00:00:00Z").today(USER);
        Result result = view.result();

        assertThat(secured.status()).isEqualTo(MabCalculator.Status.ALREADY_SECURED);
        assertThat(result.today()).isEqualTo(today);
        assertThat(result.daysRemaining()).isEqualTo(1);
        assertThat(view.includedAccounts()).containsExactly(bank, new UUID(4, 3));
        assertThat(result.inputs().availableBalance()).isEqualTo(inr("31000"));
        assertThat(result.inputs().upcomingEmis().isZero()).isTrue();
        assertThat(result.inputs().mabReserve().isZero()).isTrue();
        assertThat(result.inputs().remainingFixedCosts()).isEqualTo(inr("999"));
        assertThat(result.inputs().savingsGoal()).isEqualTo(inr("2000"));
        assertThat(result.spendableThisMonth()).isEqualTo(inr("28001"));
        assertThat(result.perDay()).isEqualTo(inr("28001"));
        assertThat(result.status()).isEqualTo(Status.OK);
    }

    @Test
    void no_accounts_and_no_obligations_is_zero_not_an_error() {
        LocalDate today = LocalDate.of(2026, 10, 13);
        when(ledger.accountsAsOf(USER, today)).thenReturn(List.of());
        when(loans.upcomingUnpaidThisMonth(USER, today, Money.INR)).thenReturn(Money.zeroInr());
        when(mab.currentStatuses(USER, today)).thenReturn(List.of());
        when(budgets.list(USER, YearMonth.of(2026, 10))).thenReturn(List.of());
        when(goals.progressAsOf(USER, today)).thenReturn(List.of());

        SafeToSpendView view = serviceAt("2026-10-13T06:00:00Z").today(USER);

        assertThat(view.result().status()).isEqualTo(Status.ZERO);
        assertThat(view.includedAccounts()).isEmpty();
    }
}
