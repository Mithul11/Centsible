package com.centsible.app.pat;

import com.centsible.testsupport.IntegrationTestBase;
import com.centsible.testsupport.ScopeProbeController;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Personal access tokens: shown once, usable until revoked or expired, never able to manage tokens. */
class PersonalAccessTokenIT extends IntegrationTestBase {

    @Test
    void created_pat_authenticates_as_its_owner_and_is_listed_without_the_raw_token() throws Exception {
        Session session = newSession();
        JsonNode created = createPat(session.accessToken(), List.of("txn:read", "budget:read"), 30);
        String rawToken = created.get("token").asText();
        assertThat(rawToken).startsWith(PersonalAccessTokenService.TOKEN_PREFIX);

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(rawToken)))
                .andExpect(status().isOk())
                .andExpect(content().string(session.userId().toString()));

        // Account endpoints are session-only: a PAT is refused whatever its scopes.
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, bearer(rawToken)))
                .andExpect(status().isForbidden());

        String listing = mvc.perform(get("/api/tokens").header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].scopes[0]").value("txn:read"))
                .andExpect(jsonPath("$[0].scopes[1]").value("budget:read"))
                .andExpect(jsonPath("$[0].revoked").value(false))
                .andReturn().getResponse().getContentAsString();
        assertThat(listing).doesNotContain(rawToken);
    }

    @Test
    void revoked_pat_is_rejected() throws Exception {
        Session session = newSession();
        JsonNode created = createPat(session.accessToken(), List.of("txn:read"), 30);
        String rawToken = created.get("token").asText();
        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(rawToken)))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/tokens/{id}", created.get("id").asText())
                        .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isNoContent());

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(rawToken)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expired_pat_is_rejected() throws Exception {
        Session session = newSession();
        String rawToken = createPat(session.accessToken(), List.of("txn:read"), 1).get("token").asText();
        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(rawToken)))
                .andExpect(status().isOk());

        clock.advance(Duration.ofDays(1));

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(rawToken)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void pat_cannot_call_token_management_endpoints() throws Exception {
        Session session = newSession();
        List<String> allScopes = List.of("txn:read", "txn:write", "budget:read", "budget:write",
                "plan:write", "import:run", "loan:read", "deals:search");
        JsonNode created = createPat(session.accessToken(), allScopes, 30);
        String pat = bearer(created.get("token").asText());

        mvc.perform(get("/api/tokens").header(HttpHeaders.AUTHORIZATION, pat))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/tokens")
                        .header(HttpHeaders.AUTHORIZATION, pat)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "minted by a PAT", "scopes", List.of("txn:read"), "expiresInDays", 30))))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/tokens/{id}", created.get("id").asText()).header(HttpHeaders.AUTHORIZATION, pat))
                .andExpect(status().isForbidden());

        // Nothing was minted and the PAT was not revoked by its own DELETE.
        mvc.perform(get("/api/tokens").header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].revoked").value(false));
    }

    @Test
    void user_cannot_see_or_revoke_another_users_pat() throws Exception {
        Session owner = newSession();
        Session other = newSession();
        JsonNode created = createPat(owner.accessToken(), List.of("txn:read"), 30);

        mvc.perform(get("/api/tokens").header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mvc.perform(delete("/api/tokens/{id}", created.get("id").asText())
                        .header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mvc.perform(get(ScopeProbeController.TXN_READ_PATH).header(HttpHeaders.AUTHORIZATION, bearer(created.get("token").asText())))
                .andExpect(status().isOk());
    }

    @Test
    void unknown_scope_is_rejected_with_bad_request_problem() throws Exception {
        Session session = newSession();

        mvc.perform(post("/api/tokens")
                        .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "bad", "scopes", List.of("admin"), "expiresInDays", 30))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Unknown scope: admin"));
    }

    @Test
    void unknown_pat_is_rejected() throws Exception {
        mvc.perform(get(ScopeProbeController.TXN_READ_PATH)
                        .header(HttpHeaders.AUTHORIZATION, bearer(PersonalAccessTokenService.TOKEN_PREFIX + "unknown")))
                .andExpect(status().isUnauthorized());
    }
}
