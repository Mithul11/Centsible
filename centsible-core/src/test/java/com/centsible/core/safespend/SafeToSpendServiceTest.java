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
import com.centsible.core.safespend.SafeToSpendService.SafeToSpendView;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SafeToSpendServiceTest {

    private static final UUID USER = UUID.randomUUID();
    // 2026-10-12T20:00Z is 13 Oct 01:30 in India: "today" must be the India date.
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-12T20:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 13);

    private final LedgerReader ledger = mock(LedgerReader.class);
    private final LoanService loans = mock(LoanService.class);
    private final MabService mab = mock(MabService.class);
    private final BudgetService budgets = mock(BudgetService.class);
    private final GoalService goals = mock(GoalService.class);
    private final SafeToSpendService service = new SafeToSpendService(ledger, loans, mab, budgets, goals, CLOCK);

    private static AccountView account(UUID id, AccountType type, String balance) {
        return new AccountView(id, type.name(), type, Money.INR, Money.inr(balance), Instant.EPOCH, 0);
    }

    /**
     * Bank 60,000 + wallet 5,000 + cash 20,000 = 85,000 available (the card's -12,000 is left out).
     * EMI 10,379.18; MAB reserve on the bank 10,000 (only included accounts count); fixed costs: rent budget 15,000
     * unspent (the over-spent fixed budget adds nothing, the non-fixed one is ignored); goal 10,000.
     * spendable = 85,000 - 10,379.18 - 10,000 - 15,000 - 10,000 = 39,620.82; 19 days left; 2,085.3063 per day.
     */
    @Test
    void assembles_inputs_in_india_time() {
        UUID bank = UUID.randomUUID();
        UUID otherBank = UUID.randomUUID();
        when(ledger.accountsAsOf(USER, TODAY)).thenReturn(List.of(
                account(bank, AccountType.BANK, "60000"),
                account(UUID.randomUUID(), AccountType.WALLET, "5000"),
                account(UUID.randomUUID(), AccountType.CASH, "20000"),
                account(UUID.randomUUID(), AccountType.CARD, "-12000")));
        when(loans.upcomingUnpaidThisMonth(USER, TODAY, Money.INR)).thenReturn(Money.inr("10379.18"));
        MabCalculator.MabResult bankMab = MabCalculator.compute(YearMonth.of(2026, 10), TODAY, Money.inr("60000"),
                Map.of(), Money.inr("10000"));
        // 60,000 for 12 closed days = 720,000 >= 10,000 x 31: already secured, reserve 0.
        assertThat(bankMab.status()).isEqualTo(MabCalculator.Status.ALREADY_SECURED);
        // An account that held 10,000 for the 12 closed days: (10,000 x 31 - 120,000) / 19 = 190,000 / 19 = 10,000.
        MabCalculator.MabResult bankMabNeeded = MabCalculator.compute(YearMonth.of(2026, 10), TODAY,
                Money.inr("10000"), Map.of(), Money.inr("10000"));
        assertThat(bankMabNeeded.requiredDailyBalance()).isEqualTo(Money.inr("10000"));
        when(mab.currentStatuses(USER, TODAY)).thenReturn(List.of(
                new MabView(bank, "bank", bankMabNeeded),
                new MabView(otherBank, "not included", bankMabNeeded)));
        when(budgets.list(USER, YearMonth.of(2026, 10))).thenReturn(List.of(
                new BudgetView(UUID.randomUUID(), "Rent", YearMonth.of(2026, 10), true,
                        BudgetProgress.of(Money.inr("15000"), Money.zeroInr()), 0),
                new BudgetView(UUID.randomUUID(), "Internet", YearMonth.of(2026, 10), true,
                        BudgetProgress.of(Money.inr("1000"), Money.inr("1200")), 0),
                new BudgetView(UUID.randomUUID(), "Food", YearMonth.of(2026, 10), false,
                        BudgetProgress.of(Money.inr("8000"), Money.inr("100")), 0)));
        when(goals.progressAsOf(USER, TODAY)).thenReturn(List.of(GoalCalculator.compute(Money.inr("120000"),
                LocalDate.of(2027, 3, 31), Money.inr("30000"), Money.inr("5000"), TODAY)));

        SafeToSpendView view = service.today(USER);

        SafeToSpendCalculator.Result result = view.result();
        assertThat(result.today()).isEqualTo(TODAY);
        assertThat(result.inputs().availableBalance()).isEqualTo(Money.inr("85000"));
        assertThat(result.inputs().upcomingEmis()).isEqualTo(Money.inr("10379.18"));
        assertThat(result.inputs().mabReserve()).isEqualTo(Money.inr("10000"));
        assertThat(result.inputs().remainingFixedCosts()).isEqualTo(Money.inr("15000"));
        assertThat(result.inputs().savingsGoal()).isEqualTo(Money.inr("10000"));
        assertThat(result.spendableThisMonth()).isEqualTo(Money.inr("39620.82"));
        assertThat(result.perDay()).isEqualTo(Money.inr("2085.3063"));
        assertThat(view.includedAccounts()).hasSize(3).doesNotContain(otherBank);
    }

    @Test
    void reports_a_shortfall_without_clamping() {
        when(ledger.accountsAsOf(USER, TODAY)).thenReturn(List.of(account(UUID.randomUUID(), AccountType.BANK, "1000")));
        when(loans.upcomingUnpaidThisMonth(USER, TODAY, Money.INR)).thenReturn(Money.inr("10379.18"));
        when(mab.currentStatuses(USER, TODAY)).thenReturn(List.of());
        when(budgets.list(USER, YearMonth.of(2026, 10))).thenReturn(List.of());
        when(goals.progressAsOf(USER, TODAY)).thenReturn(List.of());

        SafeToSpendCalculator.Result result = service.today(USER).result();

        // (1,000 - 10,379.18) / 19 = -9,379.18 / 19 = -493.6410526... -> -493.6411
        assertThat(result.perDay()).isEqualTo(Money.inr("-493.6411"));
        assertThat(result.shortfall()).isTrue();
    }
}
