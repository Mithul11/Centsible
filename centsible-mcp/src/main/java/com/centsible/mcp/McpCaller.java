package com.centsible.mcp;

import com.centsible.core.auth.Scope;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.function.ServerRequest;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The authenticated caller of one MCP HTTP request: the user and the scopes of their token. Built from the
 * Spring Security context on the request thread (after the app's bearer-token filter ran) and carried to tool
 * calls in the MCP transport context, never taken from tool arguments.
 */
public record McpCaller(UUID userId, Set<Scope> scopes) {

    public static final String CONTEXT_KEY = "centsible.mcpCaller";
    static final String SCOPE_AUTHORITY_PREFIX = "SCOPE_";

    public McpCaller {
        scopes = scopes == null || scopes.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(scopes));
    }

    /** Transport context extractor: an empty context when nobody is authenticated, so tool calls fail closed. */
    public static McpTransportContextExtractor<ServerRequest> extractor() {
        return request -> {
            McpCaller caller = from(SecurityContextHolder.getContext().getAuthentication());
            return caller == null ? McpTransportContext.EMPTY : McpTransportContext.create(Map.of(CONTEXT_KEY, caller));
        };
    }

    static McpCaller from(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return null;
        }
        UUID userId;
        try {
            userId = UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException e) {
            return null;
        }
        Set<Scope> scopes = EnumSet.noneOf(Scope.class);
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String name = authority.getAuthority();
            if (name != null && name.startsWith(SCOPE_AUTHORITY_PREFIX)) {
                for (Scope scope : Scope.values()) {
                    if (scope.value().equals(name.substring(SCOPE_AUTHORITY_PREFIX.length()))) {
                        scopes.add(scope);
                    }
                }
            }
        }
        return new McpCaller(userId, scopes);
    }
}
