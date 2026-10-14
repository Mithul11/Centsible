package com.centsible.app.planning;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.core.budget.BudgetService;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.goal.GoalCalculator;
import com.centsible.core.goal.GoalService;
import com.centsible.core.goal.GoalService.GoalView;
import com.centsible.core.loan.LoanService;
import com.centsible.core.mab.MabService;
import com.centsible.core.money.Money;
import com.centsible.core.plan.MonthlyPlan;
import com.centsible.core.plan.PlanLine;
import com.centsible.core.plan.PlanService;
import com.centsible.core.plan.PlanService.PlanView;
import com.centsible.core.recurring.RecurringService;
import com.centsible.core.safespend.SafeToSpendService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Plan discard, goal archive and MAB requirement get/delete: scopes, status codes and response shapes. */
@WebMvcTest(controllers = {GoalController.class, MabController.class, PlanController.class})
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
class PlanningFollowUpWebLayerTest {

    private static final String PLAN_PAT = "cts_pat_fu-plan";
    private static final String BUDGET_READ_PAT = "cts_pat_fu-budget-read";
    private static final String BUDGET_WRITE_PAT = "cts_pat_fu-budget-write";
    private static final String LOAN_READ_PAT = "cts_pat_fu-loan-read";
    private static final String TXN_WRITE_PAT = "cts_pat_fu-txn-write";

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
    private final UUID accountId = UUID.randomUUID();

    // ---------------------------------------------------------------- plan discard

    @Test
    void a_draft_is_discarded_with_plan_write_and_no_body() throws Exception {
        UUID planId = UUID.randomUUID();
        when(planService.discard(userId, planId, null)).thenReturn(plan(planId, MonthlyPlan.Status.DISCARDED));
        givenPat(PLAN_PAT, EnumSet.of(Scope.PLAN_WRITE));

        mvc.perform(post("/api/plans/" + planId + "/discard").header(HttpHeaders.AUTHORIZATION, bearer(PLAN_PAT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISCARDED"));
    }

    @Test
    void discard_passes_the_version_when_sent() throws Exception {
        UUID planId = UUID.randomUUID();
        when(planService.discard(userId, planId, 2L)).thenReturn(plan(planId, MonthlyPlan.Status.DISCARDED));
        mvc.perform(post("/api/plans/" + planId + "/discard").header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":2}"))
                .andExpect(status().isOk());
        verify(planService).discard(userId, planId, 2L);
    }

    @Test
    void discarding_an_approved_plan_is_409_and_another_users_is_404() throws Exception {
        UUID approved = UUID.randomUUID();
        UUID foreign = UUID.randomUUID();
        when(planService.discard(userId, approved, null))
                .thenThrow(new ConflictException("An approved plan cannot be discarded."));
        when(planService.discard(userId, foreign, null)).thenThrow(new NotFoundException("Plan"));

        mvc.perform(post("/api/plans/" + approved + "/discard").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mvc.perform(post("/api/plans/" + foreign + "/discard").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isNotFound());
    }

    @Test
    void discard_needs_plan_write() throws Exception {
        givenPat(BUDGET_WRITE_PAT, EnumSet.of(Scope.BUDGET_WRITE));
        mvc.perform(post("/api/plans/" + UUID.randomUUID() + "/discard")
                        .header(HttpHeaders.AUTHORIZATION, bearer(BUDGET_WRITE_PAT)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(planService);
    }

    @Test
    void plan_list_hides_discarded_unless_asked() throws Exception {
        when(planService.listPlans(any(), any(), anyBoolean())).thenReturn(List.of());
        mvc.perform(get("/api/plans").header(HttpHeaders.AUTHORIZATION, session())).andExpect(status().isOk());
        verify(planService).listPlans(userId, null, false);
        mvc.perform(get("/api/plans").param("includeDiscarded", "true").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk());
        verify(planService).listPlans(userId, null, true);
    }

    @Test
    void a_negative_version_is_a_field_error() throws Exception {
        mvc.perform(post("/api/plans/" + UUID.randomUUID() + "/discard").header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("expectedVersion"))
                .andExpect(jsonPath("$.errors[0].message").isString());
        verifyNoInteractions(planService);
    }

    // ---------------------------------------------------------------- goal archive

    @Test
    void a_goal_is_archived_with_budget_write() throws Exception {
        UUID goalId = UUID.randomUUID();
        Instant archivedAt = Instant.parse("2026-10-13T04:30:00Z");
        when(goalService.archive(userId, goalId, null)).thenReturn(goal(goalId, archivedAt));
        givenPat(BUDGET_WRITE_PAT, EnumSet.of(Scope.BUDGET_WRITE));

        mvc.perform(post("/api/goals/" + goalId + "/archive").header(HttpHeaders.AUTHORIZATION, bearer(BUDGET_WRITE_PAT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true))
                .andExpect(jsonPath("$.archivedAt").value("2026-10-13T04:30:00Z"))
                .andExpect(jsonPath("$.targetAmount").value("6000.00"));
    }

    @Test
    void archive_needs_budget_write_and_another_users_goal_is_404() throws Exception {
        givenPat(BUDGET_READ_PAT, EnumSet.of(Scope.BUDGET_READ));
        mvc.perform(post("/api/goals/" + UUID.randomUUID() + "/archive")
                        .header(HttpHeaders.AUTHORIZATION, bearer(BUDGET_READ_PAT)))
                .andExpect(status().isForbidden());
        verify(goalService, never()).archive(any(), any(), any());

        UUID foreign = UUID.randomUUID();
        when(goalService.archive(userId, foreign, null)).thenThrow(new NotFoundException("Savings goal"));
        mvc.perform(post("/api/goals/" + foreign + "/archive").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isNotFound());
    }

    @Test
    void goal_list_hides_archived_unless_asked() throws Exception {
        UUID active = UUID.randomUUID();
        UUID archived = UUID.randomUUID();
        when(goalService.list(userId, false)).thenReturn(List.of(goal(active, null)));
        when(goalService.list(userId, true)).thenReturn(List.of(goal(active, null),
                goal(archived, Instant.parse("2026-10-01T00:00:00Z"))));

        mvc.perform(get("/api/goals").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].archived").value(false));
        mvc.perform(get("/api/goals").param("includeArchived", "true").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].archived").value(true));
    }

    // ---------------------------------------------------------------- MAB requirement

    @Test
    void the_requirement_is_read_with_loan_read() throws Exception {
        when(mabService.getRequirement(userId, accountId))
                .thenReturn(new MabService.RequirementView(accountId, Money.inr("10000.0"), 3));
        givenPat(LOAN_READ_PAT, EnumSet.of(Scope.LOAN_READ));

        mvc.perform(get("/api/accounts/" + accountId + "/mab-requirement")
                        .header(HttpHeaders.AUTHORIZATION, bearer(LOAN_READ_PAT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requiredMab").value("10000.00"))
                .andExpect(jsonPath("$.version").value(3));
    }

    @Test
    void a_missing_requirement_or_foreign_account_is_404() throws Exception {
        when(mabService.getRequirement(userId, accountId)).thenThrow(new NotFoundException("MAB requirement"));
        mvc.perform(get("/api/accounts/" + accountId + "/mab-requirement").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        UUID foreign = UUID.randomUUID();
        when(mabService.removeRequirement(userId, foreign)).thenThrow(new NotFoundException("Account"));
        mvc.perform(delete("/api/accounts/" + foreign + "/mab-requirement").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isNotFound());
    }

    @Test
    void the_requirement_is_removed_with_txn_write_and_204() throws Exception {
        when(mabService.removeRequirement(userId, accountId)).thenReturn(true);
        givenPat(TXN_WRITE_PAT, EnumSet.of(Scope.TXN_WRITE));
        mvc.perform(delete("/api/accounts/" + accountId + "/mab-requirement")
                        .header(HttpHeaders.AUTHORIZATION, bearer(TXN_WRITE_PAT)))
                .andExpect(status().isNoContent());
        verify(mabService).removeRequirement(userId, accountId);

        // Nothing set: still 204 (idempotent delete).
        when(mabService.removeRequirement(userId, accountId)).thenReturn(false);
        mvc.perform(delete("/api/accounts/" + accountId + "/mab-requirement").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isNoContent());
    }

    @Test
    void removing_needs_txn_write() throws Exception {
        givenPat(LOAN_READ_PAT, EnumSet.of(Scope.LOAN_READ));
        mvc.perform(delete("/api/accounts/" + accountId + "/mab-requirement")
                        .header(HttpHeaders.AUTHORIZATION, bearer(LOAN_READ_PAT)))
                .andExpect(status().isForbidden());
        verify(mabService, never()).removeRequirement(any(), any());
        verify(mabService, never()).getRequirement(any(), isNull());
    }

    // ---------------------------------------------------------------- helpers

    private PlanView plan(UUID id, MonthlyPlan.Status status) {
        List<PlanLine> lines = List.of(new PlanLine(PlanLine.Kind.INCOME, "Salary", Money.inr("100000")));
        return new PlanView(id, YearMonth.of(2026, 11), status, null, Money.INR, lines,
                PlanLine.Totals.of(lines, Money.INR), Instant.EPOCH, Instant.EPOCH, null, 1);
    }

    private GoalView goal(UUID id, Instant archivedAt) {
        GoalCalculator.GoalProgress progress = GoalCalculator.compute(Money.inr("6000"), LocalDate.of(2026, 12, 31),
                Money.inr("0"), Money.inr("0"), LocalDate.of(2026, 10, 13));
        return new GoalView(id, "Trip", Instant.EPOCH, 0, progress, archivedAt);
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
