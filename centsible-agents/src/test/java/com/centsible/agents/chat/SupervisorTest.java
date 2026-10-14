package com.centsible.agents.chat;

import com.centsible.agents.AgentKind;
import com.centsible.agents.guardrail.audit.GuardrailAuditEvent;
import com.centsible.agents.testing.DemoFinanceFixture;
import com.centsible.agents.testing.FakeChatModel;
import com.centsible.core.auth.Scope;
import com.centsible.core.proposal.ProposalStatus;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.SystemMessage;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SupervisorTest {

    private final DemoFinanceFixture fixture = new DemoFinanceFixture();
    private final EnumSet<Scope> all = EnumSet.allOf(Scope.class);

    @Test
    void insightsCannotCallAWriteToolEvenIfTheModelAsksForIt() {
        FakeChatModel model = new FakeChatModel().toolCall("propose_monthly_plan",
                "{\"month\":\"2026-11\",\"lines\":[{\"kind\":\"EXPENSE\",\"category\":\"Rent\",\"amount\":\"1\"}]}");

        ChatOutcome outcome = fixture.supervisor(model).handle(fixture.userId, all, "What is my balance?", List.of(),
                ChatListener.NONE);

        assertThat(outcome.agent()).isEqualTo(AgentKind.INSIGHTS);
        assertThat(outcome.status()).isEqualTo(ChatOutcome.Status.BLOCKED);
        assertThat(outcome.toolCalls()).isEmpty();
        assertThat(fixture.proposals).isEmpty();
        assertThat(fixture.toolAudit).isEmpty();
        assertThat(fixture.guardrailAudit).anySatisfy(e -> {
            assertThat(e.kind()).isEqualTo(GuardrailAuditEvent.Kind.TOOL_CALL_BLOCKED);
            assertThat(e.toolName()).isEqualTo("propose_monthly_plan");
        });
    }

    @Test
    void plannerWriteOnlyCreatesAPendingProposal() {
        FakeChatModel model = new FakeChatModel()
                .toolCall("add_planned_event", "{\"title\":\"School fees\",\"kind\":\"EXPENSE\",\"amount\":\"45000\","
                        + "\"date\":\"2027-04-10\"}")
                .reply("I've created a proposal for you to review in the app: ₹45,000 on 2027-04-10.");

        ChatOutcome outcome = fixture.supervisor(model).handle(fixture.userId, all,
                "Plan an expense: school fees of ₹45,000 on 2027-04-10", List.of(), ChatListener.NONE);

        assertThat(outcome.status()).isEqualTo(ChatOutcome.Status.OK);
        assertThat(outcome.agent()).isEqualTo(AgentKind.PLANNER);
        assertThat(fixture.proposals).singleElement().satisfies(p -> {
            assertThat(p.status()).isEqualTo(ProposalStatus.PENDING);
            assertThat(p.createdByAgent()).isEqualTo("planner");
        });
    }

    @Test
    void ambiguousMessagesAreClassifiedOnlyAmongAgentsTheTokenSupports() {
        FakeChatModel model = new FakeChatModel().reply("planner").reply("Hello! I can help you plan.");
        List<String> events = new ArrayList<>();
        ChatListener listener = new ChatListener() {
            @Override
            public void onRoute(AgentKind agent, boolean classifiedByModel) {
                events.add(agent.agentName() + ":" + classifiedByModel);
            }
        };

        ChatOutcome outcome = fixture.supervisor(model).handle(fixture.userId,
                EnumSet.of(Scope.TXN_READ, Scope.PLAN_WRITE), "Hello there", List.of(), listener);

        assertThat(outcome.agent()).isEqualTo(AgentKind.PLANNER);
        assertThat(events).containsExactly("planner:true");
        String routerPrompt = model.prompts().get(0).getSystemMessage().getText();
        assertThat(routerPrompt).contains("Allowed answers: categorizer, insights, planner.");
        assertThat(model.prompts().get(0).getOptions()).isNotNull();
    }

    @Test
    void historyGoesIntoTheMaskedSystemPromptNotTheUserMessage() {
        FakeChatModel model = new FakeChatModel().reply("Sure.");
        List<ChatTurn> history = List.of(new ChatTurn(ChatTurn.Role.USER, "my PAN is ABCPE1234F"),
                new ChatTurn(ChatTurn.Role.ASSISTANT, "Noted."));

        fixture.supervisor(model).handle(fixture.userId, all, "What is my balance?", history, ChatListener.NONE);

        SystemMessage system = model.prompts().get(0).getSystemMessage();
        assertThat(system.getText()).contains("source=\"chat-history\"", "User: my PAN is [PAN_1]")
                .doesNotContain("ABCPE1234F");
        assertThat(model.prompts().get(0).getUserMessage().getText()).isEqualTo("What is my balance?");
    }

    @Test
    void dealsWithoutASearchProviderAndTokensWithoutAgentScopesNeverReachTheModel() {
        FakeChatModel model = new FakeChatModel();
        Supervisor notConfigured = new Supervisor(fixture.factory().create(model),
                AgentToolCallbacks.of(fixture.tools), false);

        ChatOutcome deals = notConfigured.handle(fixture.userId, all, "Cheapest flights to Goa?", List.of(), null);
        assertThat(deals.status()).isEqualTo(ChatOutcome.Status.UNAVAILABLE);
        assertThat(deals.text()).isEqualTo(Supervisor.DEALS_NOT_CONFIGURED).contains("not configured");
        assertThat(notConfigured.handle(fixture.userId, EnumSet.of(Scope.DEALS_SEARCH), "Hello", List.of(), null))
                .satisfies(o -> assertThat(o.status()).isEqualTo(ChatOutcome.Status.NOT_PERMITTED));
        assertThat(fixture.search.queries).isEmpty();
        assertThat(model.prompts()).isEmpty();
    }

    @Test
    void dealsQuestionsGoToTheDealsAgentOnlyWithDealsSearch() {
        FakeChatModel model = new FakeChatModel();
        Supervisor supervisor = fixture.supervisor(model);

        ChatOutcome refused = supervisor.handle(fixture.userId, EnumSet.of(Scope.BUDGET_READ, Scope.TXN_READ),
                "Any discounts on headphones?", List.of(), null);
        assertThat(refused.status()).isEqualTo(ChatOutcome.Status.NOT_PERMITTED);
        assertThat(refused.agent()).isEqualTo(AgentKind.DEALS);
        assertThat(refused.text()).contains("deals:search");
        assertThat(model.prompts()).isEmpty();
    }
}
