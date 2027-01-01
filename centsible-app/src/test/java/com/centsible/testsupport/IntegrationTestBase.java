package com.centsible.testsupport;

import com.centsible.app.CentsibleApplication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base for integration tests: the full application against Postgres 16 (Testcontainers), driven
 * through MockMvc so the real security filter chain runs. Every subclass shares one cached context
 * and therefore one container. Skipped, not failed, when Docker is unavailable.
 */
@SpringBootTest(classes = CentsibleApplication.class, properties = {
        // Functional tests sign up and log in many times from one address; RateLimitIT covers the limits.
        "centsible.rate-limit.login-per-ip.capacity=100000",
        "centsible.rate-limit.login-per-email.capacity=100000",
        "centsible.rate-limit.signup-per-ip.capacity=100000",
        "centsible.rate-limit.refresh-per-ip.capacity=100000"})
@AutoConfigureMockMvc
@Import(IntegrationTestConfig.class)
@Testcontainers(disabledWithoutDocker = true)
public abstract class IntegrationTestBase {

    protected static final String PASSWORD = "correct-horse-battery-staple";

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected MutableClock clock;

    @BeforeEach
    void resetClock() {
        clock.setInstant(Instant.now());
    }

    /** A synthetic, unique email so tests never collide in the shared database. */
    protected static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.test";
    }

    protected ResultActions postJson(String path, Object body) throws Exception {
        return mvc.perform(post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    protected UUID signup(String email, String password) throws Exception {
        MvcResult result = postJson("/api/auth/signup", Map.of("email", email, "password", password))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(json(result).get("id").asText());
    }

    protected ResultActions login(String email, String password) throws Exception {
        return postJson("/api/auth/login", Map.of("email", email, "password", password));
    }

    protected ResultActions refresh(String refreshToken) throws Exception {
        return postJson("/api/auth/refresh", Map.of("refreshToken", refreshToken));
    }

    /** Signs up a fresh user and logs in. */
    protected Session newSession() throws Exception {
        return signUpAndLogin();
    }

    private Session signUpAndLogin() throws Exception {
        String email = uniqueEmail();
        UUID userId = signup(email, PASSWORD);
        return sessionFrom(userId, email, json(login(email, PASSWORD).andExpect(status().isOk()).andReturn()));
    }

    /**
     * {@link #newSession()} for tests that fix {@link #clock} to another date: the access token is issued at the
     * real time, because the JWT decoder checks expiry against the system clock. The fixed date is then restored.
     */
    protected Session newSessionIssuedAtRealTime() throws Exception {
        Instant fixed = clock.instant();
        clock.setInstant(Instant.now());
        try {
            return signUpAndLogin();
        } finally {
            clock.setInstant(fixed);
        }
    }

    protected static Session sessionFrom(UUID userId, String email, JsonNode tokenResponse) {
        return new Session(userId, email, tokenResponse.get("accessToken").asText(),
                tokenResponse.get("refreshToken").asText());
    }

    /** Creates a PAT using a session token and returns the creation response. */
    protected JsonNode createPat(String sessionAccessToken, List<String> scopes, int expiresInDays) throws Exception {
        MvcResult result = mvc.perform(post("/api/tokens")
                        .header(HttpHeaders.AUTHORIZATION, bearer(sessionAccessToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "test token", "scopes", scopes, "expiresInDays", expiresInDays))))
                .andExpect(status().isCreated())
                .andReturn();
        return json(result);
    }

    protected JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    protected static String bearer(String token) {
        return "Bearer " + token;
    }

    protected record Session(UUID userId, String email, String accessToken, String refreshToken) {
    }
}
