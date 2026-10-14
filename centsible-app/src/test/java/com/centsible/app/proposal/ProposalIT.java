package com.centsible.app.proposal;

import com.centsible.core.audit.ToolAuditLog;
import com.centsible.core.audit.ToolAuditOutcome;
import com.centsible.core.auth.Scope;
import com.centsible.tools.FinanceTools;
import com.centsible.tools.ToolResults.ProposalResult;
import com.centsible.tools.context.AgentContext;
import com.centsible.tools.context.ToolScopeViolationException;
import com.centsible.testsupport.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Tool → PENDING proposal → session approval against Postgres, with the tool audit rows. Needs Docker. */
class ProposalIT extends IntegrationTestBase {

    @Autowired
    private FinanceTools tools;
    @Autowired
    private ToolAuditLog audit;

    private static ToolContext context(UUID userId, Scope... scopes) {
        return new ToolContext(Map.of(AgentContext.TOOL_CONTEXT_KEY, new AgentContext(userId, "planner", Set.of(scopes))));
    }

    @Test
    void a_planner_proposal_is_applied_only_after_the_users_session_approval() throws Exception {
        Session owner = newSession();
        Session other = newSession();

        ProposalResult proposal = tools.addPlannedEvent("Insurance premium", "EXPENSE", "18000", "2027-01-15", null,
                null, context(owner.userId(), Scope.PLAN_WRITE));
        assertThat(proposal.status()).isEqualTo("PENDING");
        String id = proposal.proposalId();

        mvc.perform(get("/api/planned-events").param("from", "2027-01-01").param("to", "2027-01-31")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner.accessToken())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

        String pat = createPat(owner.accessToken(), List.of("plan:write"), 7).get("token").asText();
        mvc.perform(post("/api/proposals/{id}/approval", id).header(HttpHeaders.AUTHORIZATION, bearer(pat)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/proposals/{id}/approval", id).header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/proposals/{id}", id).header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/proposals/{id}/approval", id).header(HttpHeaders.AUTHORIZATION, bearer(owner.accessToken())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        mvc.perform(post("/api/proposals/{id}/approval", id).header(HttpHeaders.AUTHORIZATION, bearer(owner.accessToken())))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/planned-events").param("from", "2027-01-01").param("to", "2027-01-31")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner.accessToken())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].amount").value("18000.00"));

        assertThatThrownBy(() -> tools.getBalance(null, context(owner.userId(), Scope.PLAN_WRITE)))
                .isInstanceOf(ToolScopeViolationException.class);
        assertThat(audit.recent(owner.userId())).extracting(e -> e.getOutcome())
                .contains(ToolAuditOutcome.OK, ToolAuditOutcome.DENIED);
        assertThat(audit.recent(owner.userId())).allSatisfy(e ->
                assertThat(e.getArgumentSummary()).doesNotContain("Insurance", "premium"));
        assertThat(audit.recent(other.userId())).isEmpty();
    }
}
