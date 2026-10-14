package com.centsible.agents.routing;

import com.centsible.agents.routing.IntentRouter.Intent;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** The deterministic routing table. */
class IntentRouterTest {

    private final IntentRouter router = new IntentRouter();

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', value = {
            "Categorise my Swiggy transactions | CATEGORIZER",
            "Please recategorize the laptop purchase as Electronics | CATEGORIZER",
            "Show my uncategorized items | CATEGORIZER",
            "Tag my fuel transactions as Car | CATEGORIZER",
            "Which category is the Netflix charge in? | CATEGORIZER",
            "How much did I spend in July? | INSIGHTS",
            "What is my current balance? | INSIGHTS",
            "Am I over my groceries budget? | INSIGHTS",
            "What is my loan EMI? | INSIGHTS",
            "Will I meet my MAB this month? | INSIGHTS",
            "Can I afford a ₹24,999 phone? | INSIGHTS",
            "Plan my budget for November | PLANNER",
            "Help me plan next month using my spending history | PLANNER",
            "Add an expense for my car insurance on 15 Dec | PLANNER",
            "I want to save for a trip next year | PLANNER",
            "What planned events do I have? | PLANNER",
            "Find me the best price for a 55 inch TV | DEALS",
            "Any discounts on headphones? | DEALS",
            "Hello, what can you do? | AMBIGUOUS",
            "' ' | AMBIGUOUS",
            "Categorise and plan | AMBIGUOUS"})
    void routes(String message, Intent expected) {
        assertThat(router.route(message)).isEqualTo(expected);
    }
}
