package com.centsible.app.security.ratelimit;

import com.centsible.app.security.ProblemDetailWriter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AuthRateLimitFilterTest {

    private static final RateLimitProperties.Rule LOGIN_IP = new RateLimitProperties.Rule(20, Duration.ofMinutes(1));
    private static final RateLimitProperties.Rule LOGIN_EMAIL = new RateLimitProperties.Rule(5, Duration.ofMinutes(1));
    private static final RateLimitProperties.Rule SIGNUP_IP = new RateLimitProperties.Rule(5, Duration.ofHours(1));
    private static final RateLimitProperties.Rule REFRESH_IP = new RateLimitProperties.Rule(30, Duration.ofMinutes(1));

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RecordingRateLimiter rateLimiter = new RecordingRateLimiter();
    private final AuthRateLimitFilter filter = new AuthRateLimitFilter(rateLimiter,
            new RateLimitProperties(LOGIN_IP, LOGIN_EMAIL, SIGNUP_IP, REFRESH_IP),
            new ProblemDetailWriter(objectMapper));

    @Test
    void allowed_request_continues_down_the_chain_with_a_per_ip_key() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(post("/api/auth/login"), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(rateLimiter.calls).containsExactly(new Call("login:ip:203.0.113.7", LOGIN_IP));
    }

    @Test
    void each_endpoint_uses_its_own_rule() throws Exception {
        filter.doFilter(post("/api/auth/signup"), new MockHttpServletResponse(), new MockFilterChain());
        filter.doFilter(post("/api/auth/refresh"), new MockHttpServletResponse(), new MockFilterChain());

        assertThat(rateLimiter.calls).containsExactly(
                new Call("signup:ip:203.0.113.7", SIGNUP_IP),
                new Call("refresh:ip:203.0.113.7", REFRESH_IP));
    }

    @Test
    void other_paths_and_methods_are_not_limited() throws Exception {
        MockHttpServletRequest getLogin = post("/api/auth/login");
        getLogin.setMethod("GET");

        filter.doFilter(getLogin, new MockHttpServletResponse(), new MockFilterChain());
        filter.doFilter(post("/api/auth/logout"), new MockHttpServletResponse(), new MockFilterChain());
        filter.doFilter(post("/api/tokens"), new MockHttpServletResponse(), new MockFilterChain());

        assertThat(rateLimiter.calls).isEmpty();
    }

    @Test
    void exceeded_limit_returns_429_problem_json_with_retry_after_and_stops_the_chain() throws Exception {
        rateLimiter.failWith = new RateLimitExceededException(Duration.ofMillis(12_300));
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(post("/api/auth/login"), response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("13");
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.get("status").asInt()).isEqualTo(429);
        assertThat(body.get("instance").asText()).isEqualTo("/api/auth/login");
    }

    @Test
    void unavailable_store_fails_closed_with_503() throws Exception {
        rateLimiter.failWith = new RateLimiterUnavailableException(new IllegalStateException("redis down"));
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(post("/api/auth/signup"), response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).doesNotContain("redis down");
    }

    @Test
    void retry_after_rounds_up_to_whole_seconds_and_is_at_least_one() {
        assertThat(new RateLimitExceededException(Duration.ofSeconds(60)).retryAfterSeconds()).isEqualTo(60);
        assertThat(new RateLimitExceededException(Duration.ofMillis(60_001)).retryAfterSeconds()).isEqualTo(61);
        assertThat(new RateLimitExceededException(Duration.ofNanos(1)).retryAfterSeconds()).isEqualTo(1);
        assertThat(new RateLimitExceededException(Duration.ZERO).retryAfterSeconds()).isEqualTo(1);
    }

    private static MockHttpServletRequest post(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr("203.0.113.7");
        return request;
    }

    private record Call(String key, RateLimitProperties.Rule rule) {
    }

    private static final class RecordingRateLimiter implements RateLimiter {
        private final List<Call> calls = new ArrayList<>();
        private RuntimeException failWith;

        @Override
        public void consume(String key, RateLimitProperties.Rule rule) {
            calls.add(new Call(key, rule));
            if (failWith != null) {
                throw failWith;
            }
        }
    }
}
