package com.centsible.app.chat;

import com.centsible.agents.chat.Supervisor;
import com.centsible.agents.guardrail.GuardedChatClientFactory;
import com.centsible.agents.guardrail.pii.PiiMasker;
import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimitExceededException;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.tools.ToolScopes;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** POST /api/chat with the production security chain and a scripted model behind the real guardrails. */
@WebMvcTest(controllers = ChatController.class)
@EnableConfigurationProperties(ChatProperties.class)
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class, ChatStreamService.class})
class ChatWebLayerTest {

    private static final String BALANCE = "{\"message\":\"What is my balance?\"}";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private AccessTokenIssuer accessTokenIssuer;
    @MockitoBean
    private ChatGateway gateway;
    @MockitoBean
    private PersonalAccessTokenService patService;
    @MockitoBean
    private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();

    private ScriptedModel givenModel(ScriptedModel model) {
        GuardedChatClientFactory factory = new GuardedChatClientFactory(PiiMasker.withDefaultDetectors(),
                ToolScopes.authorizer(), e -> { }, ToolCallingManager.builder().build());
        Supervisor supervisor = new Supervisor(factory.create(model), List.of(new StubBalanceTool()));
        when(gateway.supervisor()).thenReturn(Optional.of(supervisor));
        return model;
    }

    @Test
    void streams_progress_then_the_verified_reply_in_order() throws Exception {
        ScriptedModel model = givenModel(new ScriptedModel().toolCall("get_balance")
                .reply("Your balance across accounts is ₹1234.50 today, as computed by Centsible."));

        String body = stream(session(), BALANCE);

        List<String> events = events(body);
        assertThat(events.get(0)).isEqualTo("status");
        assertThat(events.subList(1, 4)).containsExactly("route", "tool", "status");
        assertThat(events.subList(4, events.size() - 1)).isNotEmpty().allMatch("delta"::equals);
        assertThat(events.get(events.size() - 1)).isEqualTo("done");
        assertThat(body).contains("{\"stage\":\"routing\"}", "{\"agent\":\"insights\",\"classifiedByModel\":false}",
                "{\"name\":\"get_balance\"}", "{\"stage\":\"verified\"}",
                "{\"status\":\"OK\",\"agent\":\"insights\",\"toolCalls\":[\"get_balance\"]}");
        assertThat(deltaText(body)).isEqualTo("Your balance across accounts is ₹1234.50 today, as computed by Centsible.");
        assertThat(model.prompts).hasSize(2);
        verify(rateLimiter).consume(eq("chat:user:" + userId), any());
    }

    @Test
    void a_reply_with_an_unverified_amount_is_never_streamed() throws Exception {
        givenModel(new ScriptedModel().toolCall("get_balance").reply("You could save ₹999 a month."));

        String body = stream(session(), BALANCE);

        assertThat(body).doesNotContain("999").contains("\"status\":\"FAILED_VERIFICATION\"");
    }

    @Test
    void a_route_the_token_cannot_use_is_refused_without_calling_the_model() throws Exception {
        ScriptedModel model = givenModel(new ScriptedModel());

        String body = stream(bearer(givenPat(EnumSet.of(Scope.PLAN_WRITE))), BALANCE);

        List<String> events = events(body);
        assertThat(events).doesNotContain("route", "tool").startsWith("status").endsWith("done").contains("delta");
        assertThat(body).contains("\"status\":\"NOT_PERMITTED\"");
        assertThat(deltaText(body)).contains("insights assistant", "budget:read loan:read");
        assertThat(model.prompts).isEmpty();
    }

    @Test
    void needs_authentication_and_an_agent_scope() throws Exception {
        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content(BALANCE))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/chat").header(HttpHeaders.AUTHORIZATION,
                                bearer(givenPat(EnumSet.of(Scope.BUDGET_WRITE, Scope.DEALS_SEARCH))))
                        .contentType(MediaType.APPLICATION_JSON).content(BALANCE))
                .andExpect(status().isForbidden());
        verifyNoInteractions(gateway, rateLimiter);
    }

    @Test
    void no_provider_is_503_problem_json() throws Exception {
        when(gateway.supervisor()).thenReturn(Optional.empty());
        mvc.perform(post("/api/chat").header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content(BALANCE))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("The assistant is not configured on this server."));
    }

    @Test
    void rate_limited_user_gets_429_and_the_model_is_not_called() throws Exception {
        ScriptedModel model = givenModel(new ScriptedModel());
        doThrow(new RateLimitExceededException(Duration.ofSeconds(30))).when(rateLimiter).consume(any(), any());
        mvc.perform(post("/api/chat").header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content(BALANCE))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "30"));
        assertThat(model.prompts).isEmpty();
    }

    @Test
    void blank_messages_and_oversized_history_are_400() throws Exception {
        mvc.perform(post("/api/chat").header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\" \"}"))
                .andExpect(status().isBadRequest());
        String turn = "{\"role\":\"USER\",\"content\":\"hi\"}";
        String history = String.join(",", java.util.Collections.nCopies(11, turn));
        mvc.perform(post("/api/chat").header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"What is my balance?\",\"history\":[" + history + "]}"))
                .andExpect(status().isBadRequest());
    }

    private String stream(String authorization, String json) throws Exception {
        MvcResult result = mvc.perform(post("/api/chat").header(HttpHeaders.AUTHORIZATION, authorization)
                        .accept(MediaType.TEXT_EVENT_STREAM).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(request().asyncStarted())
                .andReturn();
        result.getAsyncResult(10_000);
        assertThat(result.getResponse().getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        return result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static List<String> events(String body) {
        return body.lines().filter(l -> l.startsWith("event:")).map(l -> l.substring(6).trim()).toList();
    }

    private static String deltaText(String body) {
        StringBuilder sb = new StringBuilder();
        List<String> lines = body.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).equals("event:delta")) {
                String data = lines.get(i + 1).substring("data:".length());
                sb.append(data, "{\"text\":\"".length(), data.length() - 2);
            }
        }
        return sb.toString();
    }

    private String session() {
        return "Bearer " + accessTokenIssuer.issueSessionToken(userId).value();
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private String givenPat(Set<Scope> scopes) {
        String token = "cts_pat_" + UUID.randomUUID();
        when(patService.authenticate(token)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), scopes)));
        return token;
    }
}
