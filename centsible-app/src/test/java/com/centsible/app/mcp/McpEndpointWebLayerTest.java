package com.centsible.app.mcp;

import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.core.audit.ToolAuditLog;
import com.centsible.core.audit.ToolAuditOutcome;
import com.centsible.core.auth.Scope;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.money.Money;
import com.centsible.core.proposal.PlannedEventProposal;
import com.centsible.core.proposal.ProposalPayload;
import com.centsible.core.proposal.ProposalService.ProposalView;
import com.centsible.core.proposal.ProposalStatus;
import com.centsible.app.security.ratelimit.RateLimitExceededException;
import com.centsible.app.security.ratelimit.RateLimitProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The MCP endpoint behind the production filter chain, with FinanceTools over mocked core services. */
class McpEndpointWebLayerTest extends McpWebLayerSupport {

    @Autowired
    private AccessTokenIssuer accessTokenIssuer;

    @Test
    void unauthenticated_mcp_request_returns_401() throws Exception {
        mvc.perform(post("/mcp").contentType("application/json").content(INITIALIZE))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void session_jwt_is_not_accepted_on_mcp() throws Exception {
        String jwt = accessTokenIssuer.issueSessionToken(userId).value();
        mvc.perform(post("/mcp").header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                        .contentType("application/json").content(INITIALIZE))
                .andExpect(status().isForbidden());
    }

    @Test
    void lists_every_finance_tool() throws Exception {
        patGrants(EnumSet.of(Scope.TXN_READ));
        String body = rpc(initialize(), "tools/list", "{}");
        assertThat(body).contains("\"get_balance\"", "\"add_planned_event\"", "\"propose_categories\"");
    }

    @Test
    void tool_without_scope_is_an_error_and_audited_as_denied() throws Exception {
        patGrants(EnumSet.of(Scope.BUDGET_READ));
        String body = callTool(initialize(), "get_balance", "{}");

        assertThat(body).contains("\"isError\":true");
        verifyNoInteractions(accounts);
        ToolAuditLog.Entry entry = lastAudit();
        assertThat(entry.userId()).isEqualTo(userId);
        assertThat(entry.agent()).isEqualTo("mcp");
        assertThat(entry.tool()).isEqualTo("get_balance");
        assertThat(entry.outcome()).isEqualTo(ToolAuditOutcome.DENIED);
    }

    @Test
    void tool_with_scope_reads_only_the_token_users_data() throws Exception {
        patGrants(EnumSet.of(Scope.TXN_READ));
        when(accounts.listAccounts(userId)).thenReturn(List.of(new AccountView(UUID.randomUUID(), "Savings",
                AccountType.BANK, Money.INR, Money.inr("52340.75"), Instant.EPOCH, 1)));
        UUID otherUser = UUID.randomUUID();

        String body = callTool(initialize(), "get_balance", "{\"userId\":\"" + otherUser + "\"}");

        assertThat(body).contains("\"isError\":false").contains("52340.75");
        verify(accounts).listAccounts(userId);
        verify(accounts, never()).listAccounts(otherUser);
        assertThat(lastAudit().outcome()).isEqualTo(ToolAuditOutcome.OK);
        assertThat(lastAudit().agent()).isEqualTo("mcp");
    }

    @Test
    void write_tool_only_creates_a_pending_proposal() throws Exception {
        patGrants(EnumSet.of(Scope.PLAN_WRITE));
        UUID proposalId = UUID.randomUUID();
        when(proposals.propose(eq(userId), eq("mcp"), any(ProposalPayload.class))).thenAnswer(inv -> {
            ProposalPayload payload = inv.getArgument(2);
            return new ProposalView(proposalId, payload.proposalKind(), ProposalStatus.PENDING, payload, "mcp",
                    Instant.EPOCH, null, null, 0);
        });
        String date = LocalDate.now().plusDays(30).toString();

        String body = callTool(initialize(), "add_planned_event", "{\"title\":\"Insurance\",\"kind\":\"EXPENSE\","
                + "\"amount\":\"12000\",\"date\":\"" + date + "\"}");

        assertThat(body).contains("\"isError\":false").contains(proposalId.toString()).contains("PENDING");
        ArgumentCaptor<ProposalPayload> payload = ArgumentCaptor.forClass(ProposalPayload.class);
        verify(proposals).propose(eq(userId), eq("mcp"), payload.capture());
        assertThat(payload.getValue()).isInstanceOf(PlannedEventProposal.class);
        verify(proposals, never()).approve(any(), any());
        verifyNoInteractions(plans);
    }

    @Test
    void rate_limited_call_is_an_error_and_runs_nothing() throws Exception {
        patGrants(EnumSet.of(Scope.TXN_READ));
        String session = initialize();
        doThrow(new RateLimitExceededException(Duration.ofSeconds(30)))
                .when(rateLimiter).consume(anyString(), any(RateLimitProperties.Rule.class));

        String body = callTool(session, "get_balance", "{}");

        assertThat(body).contains("\"isError\":true").contains("Too many tool calls");
        verifyNoInteractions(accounts);
        verify(rateLimiter).consume(eq("mcp:user:" + userId), eq(new RateLimitProperties.Rule(60, Duration.ofMinutes(1))));
        assertThat(lastAudit().outcome()).isEqualTo(ToolAuditOutcome.DENIED);
    }
}
