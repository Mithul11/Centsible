package com.centsible.app.mcp;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.mcp.McpAutoConfiguration;
import com.centsible.mcp.McpCallLimiter;
import com.centsible.testsupport.ScopeProbeController;
import io.modelcontextprotocol.server.McpSyncServer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.server.autoconfigure.McpServerStreamableHttpWebMvcAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerObjectMapperAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** With the default configuration there is no MCP server: no beans, and {@code /mcp} is not found. */
@WebMvcTest(controllers = ScopeProbeController.class)
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class, ScopeProbeController.class, McpRateLimitConfig.class})
@ImportAutoConfiguration({McpServerObjectMapperAutoConfiguration.class, McpAutoConfiguration.class,
        McpServerStreamableHttpWebMvcAutoConfiguration.class, McpServerAutoConfiguration.class})
class McpDisabledWebLayerTest {

    private static final String PAT = "cts_pat_mcp-disabled-test-token";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ApplicationContext context;

    @MockitoBean
    private PersonalAccessTokenService patService;

    @MockitoBean
    private RateLimiter rateLimiter;

    @Test
    void no_mcp_beans_by_default() {
        assertThat(context.getBeanNamesForType(McpSyncServer.class)).isEmpty();
        assertThat(context.getBeanNamesForType(McpCallLimiter.class)).isEmpty();
        assertThat(context.getBeanNamesForType(McpAutoConfiguration.class)).isEmpty();
    }

    @Test
    void mcp_endpoint_does_not_exist_by_default() throws Exception {
        when(patService.authenticate(PAT)).thenReturn(Optional.of(new PersonalAccessTokenService.AuthenticatedToken(
                UUID.randomUUID(), UUID.randomUUID(), EnumSet.allOf(Scope.class))));

        mvc.perform(post("/mcp").header(HttpHeaders.AUTHORIZATION, "Bearer " + PAT)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void mcp_path_still_requires_authentication() throws Exception {
        mvc.perform(post("/mcp").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
    }
}
