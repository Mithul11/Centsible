package com.centsible.app.auth;

import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.core.auth.Scope;
import com.centsible.testsupport.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Signup, login and the error contract for credentials and unauthenticated requests. */
class AuthFlowIT extends IntegrationTestBase {

    @Autowired
    private JwtDecoder jwtDecoder;

    @Test
    void signup_then_login_returns_rs256_access_token_with_scopes_and_refresh_token() throws Exception {
        String email = uniqueEmail();
        UUID userId = signup(email, PASSWORD);

        JsonNode tokens = json(login(email, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andReturn());

        Jwt jwt = jwtDecoder.decode(tokens.get("accessToken").asText());
        assertThat(jwt.getHeaders()).containsEntry("alg", "RS256");
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("centsible");
        assertThat(Scope.parse(jwt.getClaimAsString(AccessTokenIssuer.SCOPE_CLAIM)))
                .isEqualTo(EnumSet.allOf(Scope.class));
        assertThat(jwt.getClaimAsString(AccessTokenIssuer.TOKEN_USE_CLAIM)).isEqualTo("session");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));

        assertThat(tokens.get("refreshToken").asText()).startsWith(RefreshTokenService.TOKEN_PREFIX);
    }

    @Test
    void access_token_authenticates_the_signed_up_user() throws Exception {
        Session session = newSession();

        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(session.userId().toString()))
                .andExpect(jsonPath("$.email").value(session.email()));
    }

    @Test
    void login_normalises_email_case_and_whitespace() throws Exception {
        String email = uniqueEmail();
        signup(email, PASSWORD);

        login("  " + email.toUpperCase() + " ", PASSWORD).andExpect(status().isOk());
    }

    @Test
    void wrong_password_and_unknown_email_return_identical_problem_details() throws Exception {
        String email = uniqueEmail();
        signup(email, PASSWORD);

        String wrongPassword = login(email, "not-the-right-password")
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.detail").value("Invalid email or password."))
                .andReturn().getResponse().getContentAsString();

        String unknownEmail = login(uniqueEmail(), PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn().getResponse().getContentAsString();

        assertThat(objectMapper.readTree(unknownEmail)).isEqualTo(objectMapper.readTree(wrongPassword));
    }

    @Test
    void duplicate_signup_is_rejected_with_conflict_even_with_different_case() throws Exception {
        String email = uniqueEmail();
        signup(email, PASSWORD);

        postJson("/api/auth/signup", Map.of("email", email.toUpperCase(), "password", PASSWORD))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void signup_with_short_password_is_rejected_with_bad_request_problem() throws Exception {
        postJson("/api/auth/signup", Map.of("email", uniqueEmail(), "password", "short"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));
    }

    /**
     * CLAUDE.md / test-writer contract: unauthenticated requests get 401 with an RFC 7807 body.
     * Also covered locally (without Docker) by BearerSecurityWebLayerTest, where it currently fails:
     * Spring Security's BearerTokenAuthenticationEntryPoint sets only the status and WWW-Authenticate
     * header and writes no body.
     */
    @Test
    void unauthenticated_request_returns_401_problem_json() throws Exception {
        mvc.perform(get("/api/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
    }
}
