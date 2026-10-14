package com.centsible.tools;

import com.centsible.core.audit.ToolAuditOutcome;
import com.centsible.core.auth.Scope;
import com.centsible.tools.context.AgentContext;
import com.centsible.tools.context.ToolScopeViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

/** Scope checks on every tool, the single tool→scope map, and what tools must never be able to do. */
class FinanceToolsScopeTest {

    static Stream<String> toolNames() {
        return ToolCalls.all().keySet().stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("toolNames")
    void a_missing_scope_is_denied_audited_and_reads_nothing(String tool) {
        ToolsFixture f = new ToolsFixture();
        EnumSet<Scope> allButRequired = EnumSet.allOf(Scope.class);
        allButRequired.removeAll(ToolScopes.required().get(tool));

        assertThatThrownBy(() -> ToolCalls.all().get(tool).apply(f.tools, f.context(allButRequired.toArray(Scope[]::new))))
                .isInstanceOf(ToolScopeViolationException.class);

        ToolAuditOutcome outcome = f.lastAudit().outcome();
        assertThat(outcome).isEqualTo(ToolAuditOutcome.DENIED);
        assertThat(f.lastAudit().tool()).isEqualTo(tool);
        assertThat(f.lastAudit().userId()).isEqualTo(f.userId);
        verifyNoInteractions(f.allServices());
        assertThat(f.ledger.isEmpty()).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("toolNames")
    void without_an_agent_context_nothing_runs(String tool) {
        ToolsFixture f = new ToolsFixture();
        assertThatThrownBy(() -> ToolCalls.all().get(tool).apply(f.tools, new ToolContext(Map.of())))
                .isInstanceOf(ToolScopeViolationException.class);
        assertThatThrownBy(() -> ToolCalls.all().get(tool).apply(f.tools, new ToolContext(Map.of(
                AgentContext.TOOL_CONTEXT_KEY, "not a context"))))
                .isInstanceOf(ToolScopeViolationException.class);
        verifyNoInteractions(f.allServices());
        verifyNoInteractions(f.audit);
    }

    @Test
    void every_tool_method_is_in_the_scope_map_with_a_non_empty_scope_set_and_vice_versa() {
        List<String> annotated = toolMethods().map(m -> m.getAnnotation(Tool.class).name()).toList();
        assertThat(annotated).doesNotHaveDuplicates();
        assertThat(annotated).containsExactlyInAnyOrderElementsOf(ToolScopes.required().keySet());
        assertThat(ToolCalls.all().keySet()).containsExactlyInAnyOrderElementsOf(
                annotated.stream().filter(n -> !n.equals(ToolNames.WEB_SEARCH_DEALS)).toList());
        ToolScopes.required().values().forEach(scopes -> assertThat(scopes).isNotEmpty());
    }

    @Test
    void no_tool_deletes_moves_money_buys_or_touches_credentials() {
        List<String> forbidden = List.of("delete", "remove", "cancel", "transfer", "purchase", "buy", "order",
                "withdraw", "send", "move", "token", "password", "credential", "approve", "reverse", "record");
        toolMethods().forEach(m -> {
            String name = m.getAnnotation(Tool.class).name() + " " + m.getName().toLowerCase();
            forbidden.forEach(word -> assertThat(name).as(m.getName()).doesNotContain(word));
        });
        // write tools are proposal tools and are exactly these three
        Set<String> writeScoped = Set.of(Scope.TXN_WRITE, Scope.PLAN_WRITE, Scope.BUDGET_WRITE, Scope.IMPORT_RUN)
                .stream().flatMap(s -> ToolScopes.required().entrySet().stream()
                        .filter(e -> e.getValue().contains(s)).map(Map.Entry::getKey))
                .collect(java.util.stream.Collectors.toSet());
        assertThat(writeScoped).containsExactlyInAnyOrder(ToolNames.ADD_PLANNED_EVENT, ToolNames.PROPOSE_CATEGORIES,
                ToolNames.PROPOSE_MONTHLY_PLAN, ToolNames.LIST_PLANNED_EVENTS, ToolNames.GET_PLAN_VS_ACTUAL);
        assertThat(ToolScopes.required().values().stream().flatMap(Set::stream))
                .doesNotContain(Scope.BUDGET_WRITE, Scope.IMPORT_RUN);
    }

    @Test
    void no_tool_takes_a_user_id() {
        toolMethods().forEach(m -> Arrays.stream(m.getParameters()).forEach(p ->
                assertThat(p.getName().toLowerCase()).as(m.getName()).doesNotContain("user")));
    }

    static Stream<Method> toolMethods() {
        return Stream.concat(Arrays.stream(FinanceTools.class.getDeclaredMethods()),
                        Arrays.stream(DealsTools.class.getDeclaredMethods()))
                .filter(m -> m.isAnnotationPresent(Tool.class));
    }
}
