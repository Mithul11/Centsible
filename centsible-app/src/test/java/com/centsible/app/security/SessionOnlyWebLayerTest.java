package com.centsible.app.security;

import com.centsible.app.auth.AuthController;
import com.centsible.app.auth.AuthService;
import com.centsible.app.auth.UserAccount;
import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@link SessionOnly} endpoints reject personal access tokens, even ones holding every scope. */
@WebMvcTest(controllers = AuthController.class)
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
class SessionOnlyWebLayerTest {

    private static final String PAT = "cts_pat_session-only-test-token";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AccessTokenIssuer accessTokenIssuer;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private PersonalAccessTokenService patService;

    @MockitoBean
    private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();

    @Test
    void pat_with_every_scope_cannot_read_the_account() throws Exception {
        when(patService.authenticate(PAT)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), EnumSet.allOf(Scope.class))));

        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + PAT))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void session_token_can_read_the_account() throws Exception {
        when(authService.getUser(userId)).thenReturn(
                new UserAccount(userId, "someone@example.test", "{bcrypt}unused", Instant.parse("2026-01-01T00:00:00Z")));
        String sessionToken = accessTokenIssuer.issueSessionToken(userId).value();

        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("someone@example.test"));
    }
}
