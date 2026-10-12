package com.centsible.app.security;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenController;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.testsupport.ScopeProbeController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The production {@link SecurityConfig} filter chain, RS256 keys and PAT provider in a web slice with no
 * database, so token-level security runs locally without Docker. The PAT service is mocked at its
 * boundary; its persistence is covered by PersonalAccessTokenIT.
 */
@WebMvcTest(controllers = {ScopeProbeController.class, PersonalAccessTokenController.class})
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class, ScopeProbeController.class})
class BearerSecurityWebLayerTest {

    private static final String PAT = "cts_pat_web-layer-test-token";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private AccessTokenIssuer accessTokenIssuer;

    @Autowired
    private TokenProperties tokenProperties;

    @MockitoBean
    private PersonalAccessTokenService patService;

    /** Required by SecurityConfig's rate-limit filter; a no-op mock lets every request through. */
    @MockitoBean
    private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();

    // ---- unauthenticated / invalid tokens -> 401 ----

    /**
     * CLAUDE.md requires RFC 7807 errors and the test contract requires 401 + problem JSON for
     * unauthenticated requests. Currently FAILS: BearerTokenAuthenticationEntryPoint writes no body.
     */
    @Test
    void unauthenticated_request_returns_401_problem_json() throws Exception {
        mvc.perform(get(ScopeProbeController.TXN_READ_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void expired_access_token_is_rejected_with_401() throws Exception {
        Clock oneHourAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(1)), ZoneOffset.UTC);
        String expired = new AccessTokenIssuer(jwtEncoder, tokenProperties, oneHourAgo)
                .issueSessionToken(userId).value();

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(expired)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("invalid_token")));
    }

    @Test
    void malformed_access_token_is_rejected_with_401() throws Exception {
        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer("not.a.jwt")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void revoked_expired_or_unknown_pat_is_rejected_with_401() throws Exception {
        when(patService.authenticate(PAT)).thenReturn(Optional.empty());

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(PAT)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("invalid_token")));
    }

    // ---- scope enforcement -> 403 ----

    @Test
    void session_token_with_all_scopes_passes_scope_check() throws Exception {
        String token = accessTokenIssuer.issueSessionToken(userId).value();

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(content().string(userId.toString()));
    }

    @Test
    void jwt_missing_required_scope_is_rejected_with_403() throws Exception {
        String token = jwt("budget:read", AccessTokenIssuer.SESSION_TOKEN_USE);

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isForbidden());
    }

    @Test
    void pat_missing_required_scope_is_rejected_with_403() throws Exception {
        patGrants(EnumSet.of(Scope.BUDGET_READ));

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(PAT)))
                .andExpect(status().isForbidden());
    }

    @Test
    void pat_with_required_scope_is_allowed() throws Exception {
        patGrants(EnumSet.of(Scope.TXN_READ));

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(PAT)))
                .andExpect(status().isOk())
                .andExpect(content().string(userId.toString()));
    }

    // ---- /api/tokens is session-only ----

    @Test
    void session_token_can_manage_tokens() throws Exception {
        when(patService.list(userId)).thenReturn(List.of());
        String token = accessTokenIssuer.issueSessionToken(userId).value();

        mvc.perform(get("/api/tokens").header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk());
    }

    @Test
    void pat_with_every_scope_cannot_call_token_endpoints() throws Exception {
        patGrants(EnumSet.allOf(Scope.class));

        mvc.perform(get("/api/tokens").header(HttpHeaders.AUTHORIZATION, bearer(PAT)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/tokens")
                        .header(HttpHeaders.AUTHORIZATION, bearer(PAT))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\",\"scopes\":[\"txn:read\"],\"expiresInDays\":30}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/tokens/{id}", UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, bearer(PAT)))
                .andExpect(status().isForbidden());

        verify(patService, never()).create(any(), anyString(), anyCollection(), anyInt());
        verify(patService, never()).revoke(any(), any());
        verify(patService, never()).list(any());
    }

    @Test
    void jwt_without_session_marker_cannot_call_token_endpoints() throws Exception {
        String token = jwt(Scope.format(EnumSet.allOf(Scope.class)), null);

        mvc.perform(get("/api/tokens").header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isForbidden());
    }

    private void patGrants(Set<Scope> scopes) {
        when(patService.authenticate(PAT)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), scopes)));
    }

    /** A validly signed JWT with custom scope / token_use claims, to isolate the converter's behaviour. */
    private String jwt(String scope, String tokenUse) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(tokenProperties.issuer())
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(now.plus(Duration.ofMinutes(5)))
                .claim(AccessTokenIssuer.SCOPE_CLAIM, scope);
        if (tokenUse != null) {
            claims.claim(AccessTokenIssuer.TOKEN_USE_CLAIM, tokenUse);
        }
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
