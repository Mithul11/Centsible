package com.centsible.app.security.ratelimit;

import com.centsible.app.CentsibleApplication;
import com.centsible.testsupport.IntegrationTestConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real Bucket4j buckets in Redis, with small limits so they are quick to exhaust. */
@SpringBootTest(classes = CentsibleApplication.class, properties = {
        "centsible.rate-limit.login-per-ip.capacity=8",
        "centsible.rate-limit.login-per-email.capacity=3",
        "centsible.rate-limit.signup-per-ip.capacity=100",
        "centsible.rate-limit.refresh-per-ip.capacity=100"})
@AutoConfigureMockMvc
@Import(IntegrationTestConfig.class)
@Testcontainers(disabledWithoutDocker = true)
class RateLimitIT {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void repeated_logins_for_one_email_are_limited_per_account() throws Exception {
        String email = "rl-" + UUID.randomUUID() + "@example.test";
        String ip = "198.51.100.1";

        for (int attempt = 1; attempt <= 3; attempt++) {
            login(email, ip).andExpect(status().isUnauthorized());
        }
        login(email, ip)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(429));
    }

    @Test
    void many_logins_from_one_address_are_limited_per_ip_across_emails() throws Exception {
        String ip = "198.51.100.2";

        for (int attempt = 1; attempt <= 8; attempt++) {
            login("rl-" + UUID.randomUUID() + "@example.test", ip).andExpect(status().isUnauthorized());
        }
        login("rl-" + UUID.randomUUID() + "@example.test", ip)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));

        // A different client address has its own bucket.
        login("rl-" + UUID.randomUUID() + "@example.test", "198.51.100.3").andExpect(status().isUnauthorized());
    }

    private ResultActions login(String email, String remoteAddress) throws Exception {
        return mvc.perform(post("/api/auth/login")
                .with(request -> {
                    request.setRemoteAddr(remoteAddress);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "wrong-password-123"))));
    }
}
