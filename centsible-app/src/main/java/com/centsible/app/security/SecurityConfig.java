package com.centsible.app.security;

import com.centsible.app.pat.PersonalAccessTokenAuthentication;
import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.ratelimit.AuthRateLimitFilter;
import com.centsible.app.security.ratelimit.RateLimitProperties;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authentication.AuthenticationManagerResolver;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * Stateless bearer-token security. Session JWTs and personal access tokens are both sent as
 * {@code Authorization: Bearer ...}; PATs are recognised by their {@code cts_pat_} prefix.
 */
@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(RateLimitProperties.class)
public class SecurityConfig {

    public static final String SCOPE_AUTHORITY_PREFIX = "SCOPE_";
    /** Granted only to interactive session tokens, never to PATs. Required for token management. */
    public static final String SESSION_AUTHORITY = "AUTH_SESSION";

    /** The MCP endpoint (centsible-mcp); it exists only when centsible.mcp.enabled=true. */
    static final String[] MCP_PATHS = {"/mcp", "/mcp/**"};

    private static final String PAT_BEARER_PREFIX = "Bearer " + PersonalAccessTokenService.TOKEN_PREFIX;

    @Bean
    public SecurityFilterChain apiSecurityFilterChain(HttpSecurity http,
                                                      JwtDecoder jwtDecoder,
                                                      PersonalAccessTokenAuthenticationProvider patProvider,
                                                      RateLimiter rateLimiter,
                                                      RateLimitProperties rateLimits,
                                                      ObjectMapper objectMapper)
            throws Exception {
        ProblemDetailWriter problemWriter = new ProblemDetailWriter(objectMapper);
        AuthenticationEntryPoint entryPoint = problemJsonEntryPoint(problemWriter);
        AccessDeniedHandler accessDeniedHandler = problemJsonAccessDeniedHandler(problemWriter);
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new AuthRateLimitFilter(rateLimiter, rateLimits, problemWriter),
                        BearerTokenAuthenticationFilter.class)
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/auth/signup", "/api/auth/login", "/api/auth/refresh")
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers("/api/tokens/**").hasAuthority(SESSION_AUTHORITY)
                        // Optional MCP server: personal access tokens only, never session JWTs.
                        .requestMatchers(MCP_PATHS).access(personalAccessTokenOnly())
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationManagerResolver(bearerAuthenticationManagerResolver(jwtDecoder, patProvider))
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler));
        return http.build();
    }

    /** Keeps the RFC 6750 {@code WWW-Authenticate} header and adds an RFC 7807 body. */
    private static AuthenticationEntryPoint problemJsonEntryPoint(ProblemDetailWriter problemWriter) {
        BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
        return (request, response, exception) -> {
            bearer.commence(request, response, exception);
            problemWriter.write(request, response, ProblemDetail.forStatusAndDetail(
                    HttpStatus.valueOf(response.getStatus()), "Authentication is required."));
        };
    }

    private static AccessDeniedHandler problemJsonAccessDeniedHandler(ProblemDetailWriter problemWriter) {
        BearerTokenAccessDeniedHandler bearer = new BearerTokenAccessDeniedHandler();
        return (request, response, exception) -> {
            bearer.handle(request, response, exception);
            problemWriter.write(request, response, ProblemDetail.forStatusAndDetail(
                    HttpStatus.FORBIDDEN, "You do not have permission to perform this action."));
        };
    }

    private static AuthorizationManager<RequestAuthorizationContext> personalAccessTokenOnly() {
        return (authentication, context) ->
                new AuthorizationDecision(authentication.get() instanceof PersonalAccessTokenAuthentication);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    private static AuthenticationManagerResolver<HttpServletRequest> bearerAuthenticationManagerResolver(
            JwtDecoder jwtDecoder, PersonalAccessTokenAuthenticationProvider patProvider) {
        JwtAuthenticationProvider jwtProvider = new JwtAuthenticationProvider(jwtDecoder);
        jwtProvider.setJwtAuthenticationConverter(new SessionJwtAuthenticationConverter());
        AuthenticationManager jwtManager = new ProviderManager(jwtProvider);
        AuthenticationManager patManager = new ProviderManager(patProvider);
        return request -> isPatRequest(request) ? patManager : jwtManager;
    }

    private static boolean isPatRequest(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        return header != null && header.startsWith(PAT_BEARER_PREFIX);
    }
}
