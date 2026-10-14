package com.centsible.app.chat;

import com.centsible.agents.chat.Supervisor;
import com.centsible.app.chat.ChatDtos.ChatRequest;
import com.centsible.app.security.CurrentUser;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.app.web.ApiException;
import com.centsible.core.auth.Scope;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * {@code POST /api/chat}: one message to the supervisor, answered as Server-Sent Events (see {@link ChatStreamService}
 * for why the reply is verified before it is streamed). Needs at least one scope an agent works with; the supervisor
 * then refuses a route the token's scopes cannot support. Errors before streaming (400, 401, 403, 429, 503) are
 * problem JSON.
 */
@RestController
@RequestMapping("/api")
public class ChatController {

    private final ChatGateway gateway;
    private final ChatStreamService streams;
    private final RateLimiter rateLimiter;
    private final ChatProperties properties;

    public ChatController(ChatGateway gateway, ChatStreamService streams, RateLimiter rateLimiter,
                          ChatProperties properties) {
        this.gateway = gateway;
        this.streams = streams;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
    }

    @PostMapping("/chat")
    @PreAuthorize("hasAnyAuthority('SCOPE_txn:read', 'SCOPE_txn:write', 'SCOPE_budget:read', 'SCOPE_loan:read',"
            + " 'SCOPE_plan:write', 'SCOPE_deals:search')")
    public SseEmitter chat(@Valid @RequestBody ChatRequest request, Authentication authentication) {
        Supervisor supervisor = gateway.supervisor().orElseThrow(ChatUnavailableException::new);
        UUID userId = CurrentUser.id(authentication);
        rateLimiter.consume("chat:user:" + userId, properties.rateLimit());
        return streams.start(supervisor, userId, scopes(authentication), request.message(), request.turns());
    }

    private static Set<Scope> scopes(Authentication authentication) {
        Set<Scope> scopes = EnumSet.noneOf(Scope.class);
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String name = authority.getAuthority();
            if (name != null && name.startsWith(SecurityConfig.SCOPE_AUTHORITY_PREFIX)) {
                try {
                    scopes.add(Scope.fromValue(name.substring(SecurityConfig.SCOPE_AUTHORITY_PREFIX.length())));
                } catch (IllegalArgumentException ignored) {
                    // not a Centsible scope
                }
            }
        }
        return scopes;
    }

    /** 503 when no LLM provider is configured. */
    static final class ChatUnavailableException extends ApiException {
        ChatUnavailableException() {
            super(HttpStatus.SERVICE_UNAVAILABLE, "The assistant is not configured on this server.");
        }
    }
}
