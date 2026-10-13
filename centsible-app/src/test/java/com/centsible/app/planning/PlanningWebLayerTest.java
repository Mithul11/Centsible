package com.centsible.app.planning;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.core.budget.BudgetProgress;
import com.centsible.core.budget.BudgetService;
import com.centsible.core.budget.BudgetService.BudgetView;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.goal.GoalService;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.loan.LoanService;
import com.centsible.core.loan.LoanService.CreateLoan;
import com.centsible.core.loan.LoanService.LoanView;
import com.centsible.core.mab.MabService;
import com.centsible.core.money.Money;
import com.centsible.core.plan.MonthlyPlan;
import com.centsible.core.plan.PlanLine;
import com.centsible.core.plan.PlanService;
import com.centsible.core.plan.PlanService.PlanView;
import com.centsible.core.recurring.RecurringService;
import com.centsible.core.safespend.SafeToSpendCalculator;
import com.centsible.core.safespend.SafeToSpendService;
import com.centsible.core.safespend.SafeToSpendService.SafeToSpendView;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Budget, goal, loan, MAB, insight and plan endpoints with the production security chain and mocked core services:
 * scopes, Idempotency-Key, session-only plan approval, string amounts and error mapping. Persistence and cross-user
 * isolation against Postgres are covered by PlanningIT.
 */
@WebMvcTest(controllers = {BudgetController.class, GoalController.class, LoanController.class, MabController.class,
        InsightsController.class, PlanController.class})
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
class PlanningWebLayerTest {

    private static final String BUDGET_READ_PAT = "cts_pat_budget-read";
    private static final String LOAN_READ_PAT = "cts_pat_loan-read";
    private static final String TXN_PAT = "cts_pat_txn";
    private static final String PLAN_PAT = "cts_pat_plan";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AccessTokenIssuer accessTokenIssuer;

    @MockitoBean
    private BudgetService budgetService;
    @MockitoBean
    private GoalService goalService;
    @MockitoBean
    private LoanService loanService;
    @MockitoBean
    private MabService mabService;
    @MockitoBean
    private RecurringService recurringService;
    @MockitoBean
    private SafeToSpendService safeToSpendService;
    @MockitoBean
    private PlanService planService;
    @MockitoBean
    private PersonalAccessTokenService patService;
    @MockitoBean
    private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();

    @Test
    void unauthenticated_requests_are_rejected() throws Exception {
        mvc.perform(get("/api/budgets")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/safe-to-spend")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/loans")).andExpect(status().isUnauthorized());
    }

    @Test
    void budget_read_scope_lists_with_string_amounts_but_cannot_write() throws Exception {
        givenPat(BUDGET_READ_PAT, EnumSet.of(Scope.BUDGET_READ));
        when(budgetService.list(userId, YearMonth.of(2026, 2))).thenReturn(List.of(new BudgetView(UUID.randomUUID(),
                "Groceries", YearMonth.of(2026, 2), false, BudgetProgress.of(Money.inr("10000"), Money.inr("8000")), 0)));

        mvc.perform(get("/api/budgets").param("month", "2026-02").header(HttpHeaders.AUTHORIZATION, bearer(BUDGET_READ_PAT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].budgeted").value("10000.00"))
                .andExpect(jsonPath("$[0].spent").value("8000.00"))
                .andExpect(jsonPath("$[0].remaining").value("2000.00"))
                .andExpect(jsonPath("$[0].percentUsed").value("80.00"))
                .andExpect(jsonPath("$[0].alert").value("NEAR_LIMIT"))
                .andExpect(jsonPath("$[0].month").value("2026-02"));

        mvc.perform(post("/api/budgets").header(HttpHeaders.AUTHORIZATION, bearer(BUDGET_READ_PAT))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"Food\",\"month\":\"2026-02\",\"amount\":\"100\"}"))
                .andExpect(status().isForbidden());
        // Another scope does not read budgets either.
        givenPat(LOAN_READ_PAT, EnumSet.of(Scope.LOAN_READ));
        mvc.perform(get("/api/budgets").header(HttpHeaders.AUTHORIZATION, bearer(LOAN_READ_PAT)))
                .andExpect(status().isForbidden());
    }

    @Test
    void malformed_month_and_amount_are_400() throws Exception {
        mvc.perform(get("/api/budgets").param("month", "2026-13").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mvc.perform(post("/api/budgets").header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"Food\",\"month\":\"2026-02\",\"amount\":\"12.12345\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(budgetService);
    }

    @Test
    void creating_a_loan_needs_txn_write_and_an_idempotency_key() throws Exception {
        String body = """
                {"name":"Car loan","principal":"500000","annualRatePercent":"9","tenureMonths":60,
                 "firstDueDate":"2026-11-05"}""";
        givenPat(LOAN_READ_PAT, EnumSet.of(Scope.LOAN_READ));
        mvc.perform(post("/api/loans").header(HttpHeaders.AUTHORIZATION, bearer(LOAN_READ_PAT))
                        .header("Idempotency-Key", "k1").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        givenPat(TXN_PAT, EnumSet.of(Scope.TXN_WRITE));
        mvc.perform(post("/api/loans").header(HttpHeaders.AUTHORIZATION, bearer(TXN_PAT))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(loanService);

        LoanView view = new LoanView(UUID.randomUUID(), "Car loan", Money.inr("500000"), new BigDecimal("9.0000"), 60,
                LocalDate.of(2026, 11, 5), Money.inr("10379.18"), null, Money.inr("122750.59"),
                Money.inr("622750.59"), 0);
        when(loanService.create(eq(userId), any(), any())).thenReturn(new IdempotentResult<>(view, true));
        mvc.perform(post("/api/loans").header(HttpHeaders.AUTHORIZATION, bearer(TXN_PAT))
                        .header("Idempotency-Key", "k1").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.emi").value("10379.18"))
                .andExpect(jsonPath("$.annualRatePercent").value("9"))
                .andExpect(jsonPath("$.totalInterest").value("122750.59"));
        ArgumentCaptor<CreateLoan> captor = ArgumentCaptor.forClass(CreateLoan.class);
        verify(loanService).create(eq(userId), any(), captor.capture());
        assertThat(captor.getValue().principal()).isEqualTo(Money.inr("500000"));
        assertThat(captor.getValue().annualRatePercent()).isEqualByComparingTo("9");
    }

    @Test
    void another_users_loan_is_404() throws Exception {
        givenPat(LOAN_READ_PAT, EnumSet.of(Scope.LOAN_READ));
        UUID loanId = UUID.randomUUID();
        when(loanService.status(userId, loanId)).thenThrow(new NotFoundException("Loan"));
        mvc.perform(get("/api/loans/{id}/status", loanId).header(HttpHeaders.AUTHORIZATION, bearer(LOAN_READ_PAT)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Loan not found."));
    }

    @Test
    void safe_to_spend_returns_a_flagged_negative_amount() throws Exception {
        givenPat(TXN_PAT, EnumSet.of(Scope.TXN_READ));
        var result = SafeToSpendCalculator.compute(LocalDate.of(2026, 2, 28), new SafeToSpendCalculator.Inputs(
                Money.inr("5000"), Money.inr("10379.18"), Money.zeroInr(), Money.zeroInr(), Money.zeroInr()));
        when(safeToSpendService.today(userId)).thenReturn(new SafeToSpendView(result, List.of()));

        mvc.perform(get("/api/safe-to-spend").header(HttpHeaders.AUTHORIZATION, bearer(TXN_PAT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.perDay").value("-5379.18"))
                .andExpect(jsonPath("$.shortfall").value(true))
                .andExpect(jsonPath("$.status").value("SHORTFALL"))
                .andExpect(jsonPath("$.daysRemaining").value(1));
    }

    @Test
    void a_token_can_draft_a_plan_but_only_a_session_can_approve_it() throws Exception {
        givenPat(PLAN_PAT, EnumSet.allOf(Scope.class));
        UUID planId = UUID.randomUUID();
        PlanView draft = plan(planId, MonthlyPlan.Status.DRAFT);
        when(planService.createDraft(eq(userId), eq(YearMonth.of(2026, 11)), any(), any())).thenReturn(draft);

        mvc.perform(post("/api/plans").header(HttpHeaders.AUTHORIZATION, bearer(PLAN_PAT))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"month":"2026-11","lines":[{"kind":"INCOME","category":"Salary","amount":"100000"},
                                 {"kind":"EXPENSE","category":"Rent","amount":"25000"}]}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.net").value("75000.00"));

        mvc.perform(post("/api/plans/{id}/approval", planId).header(HttpHeaders.AUTHORIZATION, bearer(PLAN_PAT))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":0}"))
                .andExpect(status().isForbidden());
        verify(planService, org.mockito.Mockito.never()).approve(any(), any(), anyLong());

        when(planService.approve(userId, planId, 0)).thenReturn(plan(planId, MonthlyPlan.Status.APPROVED));
        mvc.perform(post("/api/plans/{id}/approval", planId).header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void goal_contribution_requires_an_idempotency_key() throws Exception {
        mvc.perform(post("/api/goals/{id}/contributions", UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":\"500\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(goalService);
    }

    private PlanView plan(UUID id, MonthlyPlan.Status status) {
        List<PlanLine> lines = List.of(new PlanLine(PlanLine.Kind.INCOME, "Salary", Money.inr("100000")),
                new PlanLine(PlanLine.Kind.EXPENSE, "Rent", Money.inr("25000")));
        return new PlanView(id, YearMonth.of(2026, 11), status, null, Money.INR, lines,
                PlanLine.Totals.of(lines, Money.INR), Instant.EPOCH, Instant.EPOCH,
                status == MonthlyPlan.Status.APPROVED ? Instant.EPOCH : null, 0);
    }

    private String session() {
        return "Bearer " + accessTokenIssuer.issueSessionToken(userId).value();
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private void givenPat(String token, Set<Scope> scopes) {
        when(patService.authenticate(token)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), scopes)));
    }
}
