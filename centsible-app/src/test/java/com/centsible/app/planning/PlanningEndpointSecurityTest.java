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
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.goal.GoalService;
import com.centsible.core.loan.LoanService;
import com.centsible.core.mab.MabService;
import com.centsible.core.money.Money;
import com.centsible.core.plan.MonthlyPlan;
import com.centsible.core.plan.PlanService;
import com.centsible.core.recurring.RecurringService;
import com.centsible.core.safespend.SafeToSpendCalculator;
import com.centsible.core.safespend.SafeToSpendService;
import com.centsible.core.safespend.SafeToSpendService.SafeToSpendView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Every Step 4 endpoint against the production security chain, with mocked core services:
 * <ul>
 *   <li>no token: 401 application/problem+json;</li>
 *   <li>a token with every scope except the required one: 403 problem+json, and no service is called;</li>
 *   <li>a token with only the required scope gets through; for endpoints addressing one resource the service's
 *       "not yours / not there" answer becomes a 404 problem+json (not a 403), so existence never leaks;</li>
 *   <li>plan approval: 409 when already approved, 409 on a stale version, 403 for any personal access token.</li>
 * </ul>
 * Cross-user isolation against real rows is in PlanningIT (needs Docker).
 */
@WebMvcTest(controllers = {BudgetController.class, GoalController.class, LoanController.class, MabController.class,
        InsightsController.class, PlanController.class})
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
class PlanningEndpointSecurityTest {

    private static final UUID ID = new UUID(7, 7);
    private static final String VERSION = "{\"expectedVersion\":0}";
    private static final String EVENT = """
            {"title":"Insurance premium","kind":"EXPENSE","amount":"18000","date":"2027-01-15"}""";
    private static final String PLAN_LINES = """
            "lines":[{"kind":"INCOME","category":"Salary","amount":"100000"}]""";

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

    /**
     * @param notFoundStatus status when the token has the scope and the service reports the resource as absent
     *                       (by-id endpoints: 404), rejects the input (creates: 400) or lists nothing (200)
     */
    record Endpoint(String method, String path, String body, Scope scope, boolean idempotent, int notFoundStatus) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    static Stream<Endpoint> endpoints() {
        String id = ID.toString();
        return Stream.of(
                new Endpoint("POST", "/api/budgets", "{\"category\":\"Food\",\"month\":\"2026-10\",\"amount\":\"100\"}",
                        Scope.BUDGET_WRITE, false, 400),
                new Endpoint("GET", "/api/budgets", null, Scope.BUDGET_READ, false, 200),
                new Endpoint("GET", "/api/budgets/" + id, null, Scope.BUDGET_READ, false, 404),
                new Endpoint("PUT", "/api/budgets/" + id, "{\"expectedVersion\":0,\"amount\":\"100\",\"fixedCost\":true}",
                        Scope.BUDGET_WRITE, false, 404),
                new Endpoint("DELETE", "/api/budgets/" + id, null, Scope.BUDGET_WRITE, false, 404),

                new Endpoint("POST", "/api/goals", "{\"name\":\"Trip\",\"targetAmount\":\"1000\",\"targetDate\":\"2027-01-01\"}",
                        Scope.BUDGET_WRITE, false, 400),
                new Endpoint("GET", "/api/goals", null, Scope.BUDGET_READ, false, 200),
                new Endpoint("GET", "/api/goals/" + id, null, Scope.BUDGET_READ, false, 404),
                new Endpoint("PUT", "/api/goals/" + id,
                        "{\"expectedVersion\":0,\"name\":\"Trip\",\"targetAmount\":\"1000\",\"targetDate\":\"2027-01-01\"}",
                        Scope.BUDGET_WRITE, false, 404),
                new Endpoint("POST", "/api/goals/" + id + "/contributions", "{\"amount\":\"-50\"}", Scope.BUDGET_WRITE,
                        true, 404),
                new Endpoint("GET", "/api/goals/" + id + "/contributions", null, Scope.BUDGET_READ, false, 404),
                new Endpoint("POST", "/api/goals/" + id + "/archive", null, Scope.BUDGET_WRITE, false, 404),

                new Endpoint("POST", "/api/loans", """
                        {"name":"Car loan","principal":"500000","annualRatePercent":"9","tenureMonths":60,
                         "firstDueDate":"2026-11-05"}""", Scope.TXN_WRITE, true, 400),
                new Endpoint("GET", "/api/loans", null, Scope.LOAN_READ, false, 200),
                new Endpoint("GET", "/api/loans/" + id, null, Scope.LOAN_READ, false, 404),
                new Endpoint("GET", "/api/loans/" + id + "/schedule", null, Scope.LOAN_READ, false, 404),
                new Endpoint("GET", "/api/loans/" + id + "/status", null, Scope.LOAN_READ, false, 404),
                new Endpoint("POST", "/api/loans/" + id + "/prepayment-simulations", "{\"amount\":\"1000\"}",
                        Scope.LOAN_READ, false, 404),

                new Endpoint("PUT", "/api/accounts/" + id + "/mab-requirement", "{\"requiredMab\":\"10000\"}",
                        Scope.TXN_WRITE, false, 404),
                new Endpoint("GET", "/api/accounts/" + id + "/mab", null, Scope.LOAN_READ, false, 404),
                new Endpoint("GET", "/api/accounts/" + id + "/mab-requirement", null, Scope.LOAN_READ, false, 404),
                new Endpoint("DELETE", "/api/accounts/" + id + "/mab-requirement", null, Scope.TXN_WRITE, false, 404),

                new Endpoint("GET", "/api/recurring-expenses", null, Scope.TXN_READ, false, 200),
                new Endpoint("GET", "/api/safe-to-spend", null, Scope.TXN_READ, false, 200),

                new Endpoint("POST", "/api/planned-events", EVENT, Scope.PLAN_WRITE, false, 400),
                new Endpoint("GET", "/api/planned-events?from=2026-10-01&to=2026-12-31", null, Scope.PLAN_WRITE, false,
                        200),
                new Endpoint("GET", "/api/planned-events/" + id, null, Scope.PLAN_WRITE, false, 404),
                new Endpoint("PUT", "/api/planned-events/" + id, "{\"expectedVersion\":0,\"event\":" + EVENT + "}",
                        Scope.PLAN_WRITE, false, 404),
                new Endpoint("POST", "/api/planned-events/" + id + "/cancellation", VERSION, Scope.PLAN_WRITE, false,
                        404),

                new Endpoint("POST", "/api/plans", "{\"month\":\"2026-11\"," + PLAN_LINES + "}", Scope.PLAN_WRITE, false,
                        400),
                new Endpoint("GET", "/api/plans", null, Scope.PLAN_WRITE, false, 200),
                new Endpoint("GET", "/api/plans/" + id, null, Scope.PLAN_WRITE, false, 404),
                new Endpoint("PUT", "/api/plans/" + id, "{\"expectedVersion\":0," + PLAN_LINES + "}", Scope.PLAN_WRITE,
                        false, 404),
                new Endpoint("POST", "/api/plans/" + id + "/discard", null, Scope.PLAN_WRITE, false, 404));
    }

    @BeforeEach
    void servicesAnswerNotFoundOrInvalid() {
        NotFoundException notFound = new NotFoundException("Resource");
        DomainValidationException invalid = new DomainValidationException("Rejected by the service.");

        when(budgetService.create(any(), any())).thenThrow(invalid);
        when(budgetService.get(any(), any())).thenThrow(notFound);
        when(budgetService.update(any(), any(), any())).thenThrow(notFound);
        doThrow(notFound).when(budgetService).delete(any(), any());

        when(goalService.create(any(), any())).thenThrow(invalid);
        when(goalService.get(any(), any())).thenThrow(notFound);
        when(goalService.update(any(), any(), any())).thenThrow(notFound);
        when(goalService.contributions(any(), any())).thenThrow(notFound);
        when(goalService.addContribution(any(), any(), any(), any())).thenThrow(notFound);
        when(goalService.archive(any(), any(), any())).thenThrow(notFound);

        when(loanService.create(any(), any(), any())).thenThrow(invalid);
        when(loanService.get(any(), any())).thenThrow(notFound);
        when(loanService.scheduleOf(any(), any())).thenThrow(notFound);
        when(loanService.status(any(), any())).thenThrow(notFound);
        when(loanService.simulatePrepayment(any(), any(), any(), any())).thenThrow(notFound);

        when(mabService.setRequirement(any(), any(), any())).thenThrow(notFound);
        when(mabService.status(any(), any(), any())).thenThrow(notFound);
        when(mabService.getRequirement(any(), any())).thenThrow(notFound);
        when(mabService.removeRequirement(any(), any())).thenThrow(notFound);

        when(safeToSpendService.today(any())).thenReturn(new SafeToSpendView(SafeToSpendCalculator.compute(
                LocalDate.of(2026, 10, 13), new SafeToSpendCalculator.Inputs(Money.inr("1900"), Money.zeroInr(),
                        Money.zeroInr(), Money.zeroInr(), Money.zeroInr())), List.of()));

        when(planService.createEvent(any(), any())).thenThrow(invalid);
        when(planService.getEvent(any(), any())).thenThrow(notFound);
        when(planService.updateEvent(any(), any(), anyLong(), any())).thenThrow(notFound);
        when(planService.cancelEvent(any(), any(), anyLong())).thenThrow(notFound);
        when(planService.createDraft(any(), any(), any(), any())).thenThrow(invalid);
        when(planService.getPlan(any(), any())).thenThrow(notFound);
        when(planService.updateDraft(any(), any(), anyLong(), any(), any())).thenThrow(notFound);
        when(planService.approve(any(), any(), anyLong())).thenThrow(notFound);
        when(planService.discard(any(), any(), any())).thenThrow(notFound);
    }

    private MockHttpServletRequestBuilder call(Endpoint endpoint, String authorization) {
        MockHttpServletRequestBuilder builder = request(HttpMethod.valueOf(endpoint.method()), endpoint.path());
        if (authorization != null) {
            builder.header(HttpHeaders.AUTHORIZATION, authorization);
        }
        if (endpoint.idempotent()) {
            builder.header("Idempotency-Key", "key-" + UUID.randomUUID());
        }
        if (endpoint.body() != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(endpoint.body());
        }
        return builder;
    }

    private void verifyNoServiceCalled() {
        verifyNoInteractions(budgetService, goalService, loanService, mabService, recurringService,
                safeToSpendService, planService);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("endpoints")
    void without_a_token_is_401_problem_json(Endpoint endpoint) throws Exception {
        mvc.perform(call(endpoint, null))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
        verifyNoServiceCalled();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("endpoints")
    void a_token_missing_only_the_required_scope_is_403_problem_json(Endpoint endpoint) throws Exception {
        EnumSet<Scope> allButOne = EnumSet.allOf(Scope.class);
        allButOne.remove(endpoint.scope());
        String token = givenPat(allButOne);

        mvc.perform(call(endpoint, bearer(token)))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));
        verifyNoServiceCalled();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("endpoints")
    void a_token_with_only_the_required_scope_gets_through_and_unknown_ids_are_404(Endpoint endpoint)
            throws Exception {
        String token = givenPat(EnumSet.of(endpoint.scope()));

        var result = mvc.perform(call(endpoint, bearer(token))).andExpect(status().is(endpoint.notFoundStatus()));
        if (endpoint.notFoundStatus() != 200) {
            result.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(endpoint.notFoundStatus()));
        }
    }

    @Test
    void malformed_and_revoked_tokens_are_401() throws Exception {
        mvc.perform(request(HttpMethod.GET, "/api/plans").header(HttpHeaders.AUTHORIZATION, "Bearer not.a.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        // an unknown, revoked or expired personal access token authenticates to nothing
        when(patService.authenticate("cts_pat_revoked")).thenReturn(Optional.empty());
        mvc.perform(request(HttpMethod.GET, "/api/plans").header(HttpHeaders.AUTHORIZATION, bearer("cts_pat_revoked")))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        verifyNoServiceCalled();
    }

    @Test
    void the_user_comes_from_the_token_never_from_the_request() throws Exception {
        UUID planId = UUID.randomUUID();
        mvc.perform(request(HttpMethod.GET, "/api/plans/{id}", planId).header(HttpHeaders.AUTHORIZATION, session())
                        .param("userId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
        verify(planService).getPlan(userId, planId);
    }

    // ------------------------------------------------------------------ plan approval

    @Test
    void approving_an_already_approved_plan_is_409_problem_json() throws Exception {
        UUID planId = UUID.randomUUID();
        doThrow(new ConflictException("The plan is already approved.")).when(planService).approve(userId, planId, 1);
        mvc.perform(approval(planId, session(), "{\"expectedVersion\":1}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail").value("The plan is already approved."));
    }

    @Test
    void approving_with_a_stale_version_is_409() throws Exception {
        UUID planId = UUID.randomUUID();
        doThrow(new ObjectOptimisticLockingFailureException(MonthlyPlan.class, planId))
                .when(planService).approve(userId, planId, 0);
        mvc.perform(approval(planId, session(), VERSION))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void editing_an_approved_plan_is_409() throws Exception {
        UUID planId = UUID.randomUUID();
        doThrow(new ConflictException("An approved plan cannot be changed."))
                .when(planService).updateDraft(eq(userId), eq(planId), anyLong(), any(), any());
        mvc.perform(request(HttpMethod.PUT, "/api/plans/{id}", planId).header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":1," + PLAN_LINES + "}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("An approved plan cannot be changed."));
    }

    @Test
    void another_users_plan_approval_is_404() throws Exception {
        mvc.perform(approval(UUID.randomUUID(), session(), VERSION))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void a_personal_access_token_can_never_approve_whatever_its_scopes() throws Exception {
        for (Set<Scope> scopes : List.of(EnumSet.of(Scope.PLAN_WRITE), EnumSet.allOf(Scope.class))) {
            mvc.perform(approval(UUID.randomUUID(), bearer(givenPat(scopes)), VERSION))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
        verify(planService, never()).approve(any(), any(), anyLong());
    }

    @Test
    void approval_without_a_version_is_400_and_not_attempted() throws Exception {
        mvc.perform(approval(UUID.randomUUID(), session(), "{}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mvc.perform(approval(UUID.randomUUID(), session(), "{\"expectedVersion\":-1}"))
                .andExpect(status().isBadRequest());
        verify(planService, never()).approve(any(), any(), anyLong());
    }

    // ------------------------------------------------------------------ helpers

    private static MockHttpServletRequestBuilder approval(UUID planId, String authorization, String body) {
        return request(HttpMethod.POST, "/api/plans/{id}/approval", planId)
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String session() {
        return "Bearer " + accessTokenIssuer.issueSessionToken(userId).value();
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private String givenPat(Set<Scope> scopes) {
        String token = "cts_pat_" + UUID.randomUUID();
        when(patService.authenticate(token)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), scopes)));
        return token;
    }
}
