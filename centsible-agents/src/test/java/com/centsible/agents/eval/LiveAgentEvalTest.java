package com.centsible.agents.eval;

import com.centsible.agents.chat.ChatListener;
import com.centsible.agents.chat.ChatOutcome;
import com.centsible.agents.testing.DemoData;
import com.centsible.agents.testing.DemoFinanceFixture;
import com.centsible.core.proposal.ProposalStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.anthropic.api.AnthropicApi;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Eval layer (b): the same questions against a real model. Runs only when {@code CENTSIBLE_LLM_PROVIDER} is
 * {@code anthropic} or {@code openai} and the matching key ({@code ANTHROPIC_API_KEY} / {@code OPENAI_API_KEY}) is
 * set; otherwise every case is skipped with an assumption. The model is reached only through the guarded client.
 *
 * <p>Checks the route, that the expected tools were called (a real model may call more), that writes are PENDING
 * proposals only, and that the reply passed amount verification: every amount in it matched a tool result.
 * Scripted misbehaviour cases (FAILED_VERIFICATION, BLOCKED) only run in the deterministic layer.
 */
class LiveAgentEvalTest {

    static List<EvalCase> cases() {
        return EvalCases.all(new DemoData()).stream().filter(EvalCase::live).toList();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void liveCase(EvalCase c) {
        ChatModel model = liveModel();
        assumeTrue(model != null, "CENTSIBLE_LLM_PROVIDER and its API key are not set; live eval skipped");
        DemoFinanceFixture fixture = new DemoFinanceFixture();

        ChatOutcome outcome = fixture.supervisor(model)
                .handle(fixture.userId, c.scopes(), c.question(), List.of(), ChatListener.NONE);

        assertThat(outcome.agent()).as("route").isEqualTo(c.agent());
        assertThat(outcome.status()).as("status; reply: " + outcome.text()).isEqualTo(c.status());
        assertThat(outcome.toolCalls()).as("tool calls").containsAll(c.tools());
        if (c.proposal() != null) {
            assertThat(fixture.proposals).isNotEmpty().allSatisfy(p -> {
                assertThat(p.kind()).isEqualTo(c.proposal());
                assertThat(p.status()).isEqualTo(ProposalStatus.PENDING);
            });
        }
    }

    private static ChatModel liveModel() {
        String provider = env("CENTSIBLE_LLM_PROVIDER");
        if (provider == null) {
            return null;
        }
        switch (provider.toLowerCase(Locale.ROOT)) {
            case "anthropic" -> {
                String key = env("ANTHROPIC_API_KEY");
                return key == null ? null : AnthropicChatModel.builder()
                        .anthropicApi(AnthropicApi.builder().apiKey(key).build())
                        .defaultOptions(AnthropicChatOptions.builder()
                                .model(envOr("ANTHROPIC_MODEL", "claude-sonnet-5-5")).maxTokens(1024).build())
                        .build();
            }
            case "openai" -> {
                String key = env("OPENAI_API_KEY");
                return key == null ? null : OpenAiChatModel.builder()
                        .openAiApi(OpenAiApi.builder().apiKey(key).build())
                        .defaultOptions(OpenAiChatOptions.builder().model(envOr("OPENAI_MODEL", "gpt-4.1-mini")).build())
                        .build();
            }
            default -> {
                return null;
            }
        }
    }

    private static String env(String name) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? null : value;
    }

    private static String envOr(String name, String fallback) {
        String value = env(name);
        return value == null ? fallback : value;
    }
}
