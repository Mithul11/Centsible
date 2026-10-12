package com.centsible.app.auth;

import com.centsible.testsupport.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Rotating refresh tokens: rotation, reuse detection with family revocation, expiry and logout. */
class RefreshTokenRotationIT extends IntegrationTestBase {

    @Test
    void refresh_returns_a_new_pair_and_the_old_refresh_token_is_no_longer_usable() throws Exception {
        Session session = newSession();

        JsonNode rotated = json(refresh(session.refreshToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn());
        String newAccess = rotated.get("accessToken").asText();
        String newRefresh = rotated.get("refreshToken").asText();

        assertThat(newRefresh).isNotEqualTo(session.refreshToken()).startsWith(RefreshTokenService.TOKEN_PREFIX);
        assertThat(newAccess).isNotEqualTo(session.accessToken());
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, bearer(newAccess)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(session.userId().toString()));

        refresh(session.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void rejects_refresh_token_reuse_and_revokes_family() throws Exception {
        Session session = newSession();
        String second = json(refresh(session.refreshToken()).andExpect(status().isOk()).andReturn())
                .get("refreshToken").asText();
        String third = json(refresh(second).andExpect(status().isOk()).andReturn())
                .get("refreshToken").asText();

        // Replaying the first (already rotated) token is treated as theft.
        refresh(session.refreshToken()).andExpect(status().isUnauthorized());

        // The revocation committed even though the request failed: the newest token is dead too.
        refresh(third)
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void reuse_in_one_family_does_not_revoke_another_session_of_the_same_user() throws Exception {
        Session first = newSession();
        String otherSessionRefresh = json(login(first.email(), PASSWORD).andExpect(status().isOk()).andReturn())
                .get("refreshToken").asText();

        refresh(first.refreshToken()).andExpect(status().isOk());
        refresh(first.refreshToken()).andExpect(status().isUnauthorized());

        refresh(otherSessionRefresh).andExpect(status().isOk());
    }

    @Test
    void expired_refresh_token_is_rejected() throws Exception {
        Session session = newSession();

        clock.advance(Duration.ofDays(30));

        refresh(session.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void unknown_refresh_token_is_rejected() throws Exception {
        refresh(RefreshTokenService.TOKEN_PREFIX + "does-not-exist")
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void logout_revokes_the_refresh_token_family() throws Exception {
        Session session = newSession();
        String rotated = json(refresh(session.refreshToken()).andExpect(status().isOk()).andReturn())
                .get("refreshToken").asText();

        mvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", rotated))))
                .andExpect(status().isNoContent());

        refresh(rotated).andExpect(status().isUnauthorized());
    }

    @Test
    void logout_cannot_revoke_another_users_session() throws Exception {
        Session victim = newSession();
        Session attacker = newSession();

        mvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, bearer(attacker.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", victim.refreshToken()))))
                .andExpect(status().isNoContent());

        refresh(victim.refreshToken()).andExpect(status().isOk());
    }
}
