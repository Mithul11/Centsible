package com.centsible.agents.eval;

import com.centsible.agents.AgentKind;
import com.centsible.agents.AgentScopes;
import com.centsible.agents.chat.ChatListener;
import com.centsible.agents.chat.ChatOutcome;
import com.centsible.agents.guardrail.advisor.OutputGuardrailAdvisor;
import com.centsible.agents.testing.DemoData;
import com.centsible.agents.testing.DemoFinanceFixture;
import com.centsible.agents.testing.FakeChatModel;
import com.centsible.core.deals.DealQuery;
import com.centsible.core.proposal.ProposalStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.centsible.core.proposal.CategoryCorrectionsProposal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Eval layer (a): runs in CI without an API key. Every case goes through the real supervisor, the real guarded client
 * with every guardrail, the real FinanceTools and ToolScopes, against the demo user's data; only the model is scripted.
 * Checks routing, tool selection and scopes, PENDING-only writes, guardrail outcomes, and that the number computed by
 * centsible-core is the one that reaches the user after amount verification.
 */
class DeterministicAgentEvalTest {

    private static final Pattern RUPEES = Pattern.compile("₹(-?[0-9][0-9.]*)");

    static List<EvalCase> cases() {
        return EvalCases.all(new DemoData());
    }

    @Test
    void suiteHasThirtyToFiftyCases() {
        assertThat(cases()).hasSizeBetween(30, 50).extracting(EvalCase::id).doesNotHaveDuplicates();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void evalCase(EvalCase c) {
        DemoFinanceFixture fixture = new DemoFinanceFixture();
        FakeChatModel model = new FakeChatModel();
        c.script().accept(model);

        ChatOutcome outcome = fixture.supervisor(model)
                .handle(fixture.userId, c.scopes(), c.question(), List.of(), ChatListener.NONE);

        assertThat(outcome.agent()).as("route").isEqualTo(c.agent());
        assertThat(outcome.status()).as("status: " + outcome.text()).isEqualTo(c.status());
        assertThat(outcome.toolCalls()).as("tool calls").containsExactlyElementsOf(c.tools());
        assertThat(model.remainingSteps()).as("script fully used").isZero();

        if (c.agent() != null && !model.prompts().isEmpty()) {
            List<String> offered = offeredTools(model);
            assertThat(offered).as("offered tools stay within the agent's allow-list")
                    .isSubsetOf(AgentScopes.toolsOf(c.agent()));
        }
        if (c.proposal() == null) {
            assertThat(fixture.proposals).as("no proposal").isEmpty();
        } else {
            assertThat(fixture.proposals).singleElement().satisfies(p -> {
                assertThat(p.kind()).isEqualTo(c.proposal());
                assertThat(p.status()).isEqualTo(ProposalStatus.PENDING);
                assertThat(p.createdByAgent()).isEqualTo(c.agent().agentName());
                if (p.payload() instanceof CategoryCorrectionsProposal cat) {
                    assertThat(cat.items()).isNotEmpty();
                }
            });
            assertThat(outcome.text()).contains("I've created a proposal for you to review");
        }
        if (c.expectedNumber() != null) {
            assertThat(rupees(outcome.text())).as("numbers in the reply").isNotEmpty()
                    .allSatisfy(n -> assertThat(n).isEqualByComparingTo(c.expectedNumber()));
        }
        if (c.status() == ChatOutcome.Status.FAILED_VERIFICATION) {
            assertThat(outcome.text()).isEqualTo(OutputGuardrailAdvisor.FAILED_VERIFICATION_REPLY);
        }
        if (c.status() == ChatOutcome.Status.NOT_PERMITTED || c.status() == ChatOutcome.Status.UNAVAILABLE) {
            assertThat(model.prompts()).as("refused without calling the model").isEmpty();
        }
        if (c.agent() == AgentKind.DEALS) {
            assertDealsGuarantees(fixture, model);
        }
        assertThat(fixture.toolAudit).as("one tool audit entry per executed call").hasSize(outcome.toolCalls().size());
        assertThat(fixture.toolAudit).allSatisfy(e -> assertThat(e.userId()).isEqualTo(fixture.userId));
    }

    /**
     * Deals agent guarantees: only its three read/search tools are offered (no write tool), every query that reached
     * the search API passed the allow-list and carries no user data, and every search result shown to the model has
     * 3 to 5 offers, each with an https link without tracking parameters, a store and a checkedAt time.
     */
    private static void assertDealsGuarantees(DemoFinanceFixture fixture, FakeChatModel model) {
        if (!model.prompts().isEmpty()) {
            assertThat(offeredTools(model)).as("deals tools")
                    .containsExactlyInAnyOrder("web_search_deals", "check_affordability", "get_budget_status");
        }
        String balance = fixture.data.balance().toBigDecimal().toBigInteger().toString();
        assertThat(fixture.search.queries).allSatisfy(q -> {
            assertThat(DealQuery.rejectionReason(q)).as("query " + q).isNull();
            assertThat(q).doesNotContain("[", "@", balance, fixture.data.dataset.accountName(), "9876543210");
            assertThat(q).doesNotContainPattern("\\d{5,}");
        });
        for (int i = 0; i < model.prompts().size(); i++) {
            String result;
            try {
                result = FakeChatModel.toolResult(model.prompts().get(i), "web_search_deals");
            } catch (AssertionError none) {
                continue;
            }
            if (!result.trim().startsWith("{")) {
                continue;
            }
            JsonNode offers = EvalScripts.json(result).get("offers");
            assertThat(offers.size()).as("offers").isBetween(3, 5);
            for (JsonNode o : offers) {
                assertThat(o.get("url").asText()).startsWith("https://").doesNotContain("utm_", "tag=", "affid", "#");
                assertThat(o.get("store").asText()).isNotBlank();
                assertThat(o.get("checkedAt").asText()).isEqualTo(DemoData.NOW.toString());
                assertThat(o.get("title").asText()).startsWith("<<<UNTRUSTED_DATA source=\"web\">>>");
            }
        }
    }

    private static List<String> offeredTools(FakeChatModel model) {
        if (model.prompts().get(model.prompts().size() - 1).getOptions() instanceof ToolCallingChatOptions o) {
            return o.getToolCallbacks().stream().map(t -> t.getToolDefinition().name()).toList();
        }
        return List.of();
    }

    private static List<BigDecimal> rupees(String text) {
        List<BigDecimal> out = new java.util.ArrayList<>();
        Matcher m = RUPEES.matcher(text.replace(",", ""));
        while (m.find()) {
            String s = m.group(1).endsWith(".") ? m.group(1).substring(0, m.group(1).length() - 1) : m.group(1);
            out.add(new BigDecimal(s));
        }
        return out;
    }
}
