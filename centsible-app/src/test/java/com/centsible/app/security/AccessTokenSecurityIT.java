package com.centsible.app.security;

import com.centsible.testsupport.IntegrationTestBase;
import com.centsible.testsupport.ScopeProbeController;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Session access-token expiry and scope enforcement through the full filter chain. */
class AccessTokenSecurityIT extends IntegrationTestBase {

    /**
     * The services' clock is set one hour back for login, so the issued token expired 45 minutes ago.
     * The JWT decoder validates {@code exp} against real time (with 60s skew), so it must reject it.
     */
    @Test
    void expired_access_token_is_rejected_with_401() throws Exception {
        String email = uniqueEmail();
        signup(email, PASSWORD);
        clock.setInstant(Instant.now().minus(Duration.ofHours(1)));
        String expiredAccessToken = json(login(email, PASSWORD).andExpect(status().isOk()).andReturn())
                .get("accessToken").asText();
        clock.setInstant(Instant.now());

        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, bearer(expiredAccessToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("invalid_token")));
    }

    @Test
    void malformed_access_token_is_rejected_with_401() throws Exception {
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, bearer("not.a.jwt")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void session_token_carries_every_scope_and_passes_scope_check() throws Exception {
        Session session = newSession();

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH)
                        .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(content().string(session.userId().toString()));
    }

    @Test
    void token_missing_required_scope_is_rejected_with_403() throws Exception {
        Session session = newSession();
        String budgetOnlyPat = createPat(session.accessToken(), List.of("budget:read"), 30).get("token").asText();

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(budgetOnlyPat)))
                .andExpect(status().isForbidden());
    }

    @Test
    void token_with_required_scope_is_allowed() throws Exception {
        Session session = newSession();
        String txnReadPat = createPat(session.accessToken(), List.of("txn:read"), 30).get("token").asText();

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(txnReadPat)))
                .andExpect(status().isOk())
                .andExpect(content().string(session.userId().toString()));
    }
}
