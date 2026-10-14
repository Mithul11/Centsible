package com.centsible.mcp;

import com.centsible.core.audit.ToolAuditLog;
import com.centsible.core.auth.Scope;
import com.centsible.tools.ToolCallException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class McpCallerTest {

    @Test
    void caller_is_the_authenticated_user_with_its_scope_authorities_only() {
        UUID userId = UUID.randomUUID();
        TestingAuthenticationToken auth = new TestingAuthenticationToken(userId.toString(), null,
                "SCOPE_txn:read", "SCOPE_loan:read", "SCOPE_unknown", "AUTH_SESSION");
        auth.setAuthenticated(true);

        McpCaller caller = McpCaller.from(auth);

        assertThat(caller.userId()).isEqualTo(userId);
        assertThat(caller.scopes()).containsExactlyInAnyOrder(Scope.TXN_READ, Scope.LOAN_READ);
    }

    @Test
    void no_caller_without_an_authenticated_user() {
        assertThat(McpCaller.from(null)).isNull();
        assertThat(McpCaller.from(new AnonymousAuthenticationToken("k", "anonymous",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")))).isNull();
        TestingAuthenticationToken notAUser = new TestingAuthenticationToken("alice", null, "SCOPE_txn:read");
        notAUser.setAuthenticated(true);
        assertThat(McpCaller.from(notAUser)).isNull();
    }

    @Test
    void tool_call_without_mcp_caller_fails_closed() {
        ToolCallback delegate = mock(ToolCallback.class);
        McpCallLimiter limiter = mock(McpCallLimiter.class);
        ScopedMcpToolCallback callback = new ScopedMcpToolCallback(delegate, mock(ToolAuditLog.class), limiter,
                new McpProperties.RateLimit(60, Duration.ofMinutes(1)));

        assertThatThrownBy(() -> callback.call("{}")).isInstanceOf(ToolCallException.class);
        assertThatThrownBy(() -> callback.call("{\"userId\":\"" + UUID.randomUUID() + "\"}",
                new ToolContext(Map.of("userId", UUID.randomUUID()))))
                .isInstanceOf(ToolCallException.class)
                .hasMessage(ScopedMcpToolCallback.NOT_AUTHENTICATED);
        verifyNoInteractions(limiter);
        verify(delegate, never()).call(any(), any());
    }

    @Test
    void rate_limit_defaults_to_sixty_per_minute() {
        McpProperties properties = new McpProperties(true, null);
        assertThat(properties.rateLimit().capacity()).isEqualTo(60);
        assertThat(properties.rateLimit().period()).isEqualTo(Duration.ofMinutes(1));
    }
}
