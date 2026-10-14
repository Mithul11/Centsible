package com.centsible.app.mcp;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.audit.ToolAuditLog;
import com.centsible.core.auth.Scope;
import com.centsible.core.budget.BudgetService;
import com.centsible.core.budget.SpendingHistoryService;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.loan.LoanService;
import com.centsible.core.mab.MabService;
import com.centsible.core.plan.PlanService;
import com.centsible.core.plan.PlanVsActualService;
import com.centsible.core.proposal.ProposalService;
import com.centsible.core.safespend.PaymentSimulationService;
import com.centsible.mcp.McpAutoConfiguration;
import com.centsible.testsupport.ScopeProbeController;
import com.centsible.tools.FinanceTools;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.mcp.server.autoconfigure.McpServerStreamableHttpWebMvcAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerObjectMapperAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web slice with the production security chain, the Spring AI MCP server (streamable HTTP) and centsible-mcp
 * enabled. Core services, the PAT store and the Redis rate limiter are mocked at their boundaries; no network.
 */
@WebMvcTest(controllers = ScopeProbeController.class, properties = "centsible.mcp.enabled=true")
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class, ScopeProbeController.class, FinanceTools.class,
        McpRateLimitConfig.class})
@ImportAutoConfiguration({McpServerObjectMapperAutoConfiguration.class, McpAutoConfiguration.class,
        McpServerStreamableHttpWebMvcAutoConfiguration.class, McpServerAutoConfiguration.class})
abstract class McpWebLayerSupport {

    static final String PAT = "cts_pat_mcp-web-layer-test-token";
    static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{"
            + "\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},"
            + "\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}}";
    private static final String ACCEPT = "application/json, text/event-stream";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    PersonalAccessTokenService patService;
    @MockitoBean
    RateLimiter rateLimiter;
    @MockitoBean
    ToolAuditLog audit;
    @MockitoBean
    AccountService accounts;
    @MockitoBean
    TransactionService transactions;
    @MockitoBean
    BudgetService budgets;
    @MockitoBean
    SpendingHistoryService spending;
    @MockitoBean
    LoanService loans;
    @MockitoBean
    MabService mab;
    @MockitoBean
    PaymentSimulationService payments;
    @MockitoBean
    PlanService plans;
    @MockitoBean
    PlanVsActualService planVsActual;
    @MockitoBean
    ProposalService proposals;

    final UUID userId = UUID.randomUUID();
    private final AtomicInteger ids = new AtomicInteger(10);

    void patGrants(Set<Scope> scopes) {
        when(patService.authenticate(PAT)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), scopes)));
    }

    /** Runs the MCP handshake with the PAT and returns the session ID. */
    String initialize() throws Exception {
        MvcResult result = mvc.perform(post("/mcp").header(HttpHeaders.AUTHORIZATION, "Bearer " + PAT)
                        .header(HttpHeaders.ACCEPT, ACCEPT).contentType("application/json").content(INITIALIZE))
                .andExpect(status().isOk()).andReturn();
        String session = result.getResponse().getHeader("Mcp-Session-Id");
        assertThat(session).isNotBlank();
        mvc.perform(post("/mcp").header(HttpHeaders.AUTHORIZATION, "Bearer " + PAT).header("Mcp-Session-Id", session)
                        .header(HttpHeaders.ACCEPT, ACCEPT).contentType("application/json")
                        .content("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"))
                .andExpect(status().isAccepted());
        return session;
    }

    String callTool(String session, String tool, String arguments) throws Exception {
        return rpc(session, "tools/call", "{\"name\":\"" + tool + "\",\"arguments\":" + arguments + "}");
    }

    /** Sends one JSON-RPC request; the reply arrives as a server-sent event in the response body. */
    String rpc(String session, String method, String params) throws Exception {
        String request = "{\"jsonrpc\":\"2.0\",\"id\":" + ids.incrementAndGet() + ",\"method\":\"" + method
                + "\",\"params\":" + params + "}";
        MvcResult result = mvc.perform(post("/mcp").header(HttpHeaders.AUTHORIZATION, "Bearer " + PAT)
                        .header("Mcp-Session-Id", session).header(HttpHeaders.ACCEPT, ACCEPT)
                        .contentType("application/json").content(request))
                .andReturn();
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    ToolAuditLog.Entry lastAudit() {
        ArgumentCaptor<ToolAuditLog.Entry> captor = ArgumentCaptor.forClass(ToolAuditLog.Entry.class);
        verify(audit, atLeastOnce()).record(captor.capture());
        List<ToolAuditLog.Entry> all = captor.getAllValues();
        return all.get(all.size() - 1);
    }
}
