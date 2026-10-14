package com.centsible.app.proposal;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.plan.PlannedEvent;
import com.centsible.core.proposal.PlannedEventProposal;
import com.centsible.core.proposal.ProposalKind;
import com.centsible.core.proposal.ProposalService;
import com.centsible.core.proposal.ProposalService.ProposalView;
import com.centsible.core.proposal.ProposalStatus;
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
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Proposal endpoints with the production security chain: plan:write reads, session-only decisions. */
@WebMvcTest(controllers = ProposalController.class)
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
class ProposalWebLayerTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private AccessTokenIssuer accessTokenIssuer;
    @MockitoBean
    private ProposalService proposalService;
    @MockitoBean
    private PersonalAccessTokenService patService;
    @MockitoBean
    private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();

    private ProposalView view(ProposalStatus status) {
        return new ProposalView(id, ProposalKind.PLANNED_EVENT, status, new PlannedEventProposal("Premium",
                PlannedEvent.Kind.EXPENSE, "18000", LocalDate.of(2027, 1, 15), null, null), "planner",
                Instant.parse("2026-10-14T06:30:00Z"), null, null, 0);
    }

    @Test
    void session_lists_and_reads_with_typed_payload_and_string_amounts() throws Exception {
        when(proposalService.list(userId, ProposalStatus.PENDING, 50)).thenReturn(List.of(view(ProposalStatus.PENDING)));
        mvc.perform(get("/api/proposals").param("status", "PENDING").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].kind").value("PLANNED_EVENT"))
                .andExpect(jsonPath("$[0].status").value("PENDING"))
                .andExpect(jsonPath("$[0].payload.amount").value("18000.00"))
                .andExpect(jsonPath("$[0].payload.date").value("2027-01-15"));
    }

    @Test
    void reads_need_plan_write_and_unknown_ids_are_404() throws Exception {
        mvc.perform(get("/api/proposals")).andExpect(status().isUnauthorized());
        EnumSet<Scope> allButPlan = EnumSet.allOf(Scope.class);
        allButPlan.remove(Scope.PLAN_WRITE);
        mvc.perform(get("/api/proposals").header(HttpHeaders.AUTHORIZATION, bearer(givenPat(allButPlan))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(proposalService);

        when(proposalService.get(any(), any())).thenThrow(new NotFoundException("Proposal"));
        mvc.perform(get("/api/proposals/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, bearer(givenPat(EnumSet.of(Scope.PLAN_WRITE)))))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void a_personal_access_token_can_never_approve_or_reject() throws Exception {
        for (Set<Scope> scopes : List.of(EnumSet.of(Scope.PLAN_WRITE), EnumSet.allOf(Scope.class))) {
            String pat = bearer(givenPat(scopes));
            mvc.perform(post("/api/proposals/{id}/approval", id).header(HttpHeaders.AUTHORIZATION, pat))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
            mvc.perform(post("/api/proposals/{id}/rejection", id).header(HttpHeaders.AUTHORIZATION, pat))
                    .andExpect(status().isForbidden());
        }
        verify(proposalService, never()).approve(any(), any());
        verify(proposalService, never()).reject(any(), any());
    }

    @Test
    void session_approves_once_and_a_second_decision_is_409() throws Exception {
        when(proposalService.approve(userId, id)).thenReturn(view(ProposalStatus.APPROVED))
                .thenThrow(new ConflictException("The proposal was already approved."));
        mvc.perform(post("/api/proposals/{id}/approval", id).header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        mvc.perform(post("/api/proposals/{id}/approval", id).header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("The proposal was already approved."));
    }

    @Test
    void session_rejects_and_another_users_proposal_is_404() throws Exception {
        when(proposalService.reject(userId, id)).thenReturn(view(ProposalStatus.REJECTED));
        mvc.perform(post("/api/proposals/{id}/rejection", id).header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        UUID other = UUID.randomUUID();
        when(proposalService.approve(userId, other)).thenThrow(new NotFoundException("Proposal"));
        mvc.perform(post("/api/proposals/{id}/approval", other).header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isNotFound());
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
