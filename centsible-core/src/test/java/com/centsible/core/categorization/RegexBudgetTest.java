package com.centsible.core.categorization;

import com.centsible.core.categorization.CategoryRuleService.CreateRule;
import com.centsible.core.categorization.CategoryRuleService.RuleSet;
import com.centsible.core.categorization.CategoryRuleService.RuleView;
import com.centsible.core.common.DomainValidationException;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Bounds on the regex work one request can cause: a read budget per row shared by all regex rules, a total budget
 * per request after which regex rules stop matching (other rules still apply), and a low cap on regex rules.
 */
class RegexBudgetTest {

    /** Exponential backtracking on {@link #HOSTILE}: always exhausts whatever budget it is given. */
    private static final Pattern CATASTROPHIC = BoundedRegex.compile("(a+)+$");
    private static final String HOSTILE = "a".repeat(40) + "!";

    private final InMemoryCategoryRules rules = new InMemoryCategoryRules();
    private final UUID user = UUID.randomUUID();

    @Test
    void the_limits_are_the_documented_values() {
        assertThat(BoundedRegex.MAX_CHAR_READS).isEqualTo(200_000);
        assertThat(BoundedRegex.MAX_REQUEST_CHAR_READS).isEqualTo(100_000_000L);
        assertThat(CategoryRuleService.MAX_REGEX_RULES_PER_USER).isEqualTo(25);
        assertThat(CategoryRuleService.MAX_RULES_PER_USER).isEqualTo(500);
    }

    // ---------------------------------------------------------------- per-row budget, shared by every rule

    @Test
    void one_rows_budget_is_shared_by_all_regex_rules_on_that_row() {
        BoundedRegex.Budget budget = new BoundedRegex.Budget(1_000_000, 300);
        budget.startRow();

        assertThat(BoundedRegex.find(CATASTROPHIC, HOSTILE, budget)).isFalse();
        assertThat(budget.rowRemaining()).isZero();
        assertThat(budget.requestRemaining()).isEqualTo(999_700);

        // A trivially matching second rule gets nothing more on this row.
        assertThat(BoundedRegex.find(BoundedRegex.compile("a"), HOSTILE, budget)).isFalse();
        assertThat(budget.requestRemaining()).isEqualTo(999_700);

        // The next row gets a fresh allowance.
        budget.startRow();
        assertThat(budget.rowRemaining()).isEqualTo(300);
        assertThat(BoundedRegex.find(BoundedRegex.compile("a"), HOSTILE, budget)).isTrue();
        assertThat(budget.requestRemaining()).isEqualTo(999_699);
    }

    // ---------------------------------------------------------------- per-request budget

    @Test
    void the_request_budget_runs_out_after_an_exact_number_of_reads() {
        BoundedRegex.Budget budget = new BoundedRegex.Budget(1_000, 300);

        for (int row = 1; row <= 3; row++) {
            budget.startRow();
            assertThat(BoundedRegex.find(CATASTROPHIC, HOSTILE, budget)).isFalse();
        }
        assertThat(budget.requestRemaining()).isEqualTo(100);
        assertThat(budget.requestExhausted()).isFalse();

        budget.startRow();
        assertThat(budget.rowRemaining()).as("last row only gets what is left").isEqualTo(100);
        assertThat(BoundedRegex.find(CATASTROPHIC, HOSTILE, budget)).isFalse();
        assertThat(budget.requestRemaining()).isZero();
        assertThat(budget.requestExhausted()).isTrue();

        budget.startRow();
        assertThat(budget.rowRemaining()).isZero();
        assertThat(BoundedRegex.find(BoundedRegex.compile("a"), "a", budget)).isFalse();
    }

    @Test
    void after_the_request_budget_is_spent_regex_rules_stop_but_other_rules_still_categorise() {
        rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "(a+)+$", "Never", 1));
        rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "^zz", "Zed", 2));
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "aaaa", "Fallback", 500));
        BoundedRegex.Budget budget = new BoundedRegex.Budget(1_000, 300);
        RuleSet ruleSet = rules.service.ruleSet(user, budget);

        // 300 + 300 + 300 + 100 reads: four hostile rows spend the whole request budget.
        for (int row = 1; row <= 4; row++) {
            assertThat(ruleSet.match(HOSTILE)).map(CategorySuggestion::category).contains("Fallback");
        }
        assertThat(budget.requestExhausted()).isTrue();

        assertThat(ruleSet.match("zz top")).as("regex rules no longer run").isEmpty();
        assertThat(ruleSet.match("aaaa store")).map(CategorySuggestion::category).contains("Fallback");

        // A new request starts with a fresh budget.
        assertThat(rules.service.ruleSet(user).match("zz top")).map(CategorySuggestion::category).contains("Zed");
    }

    @Test
    void ordinary_regex_rules_fit_comfortably_in_the_default_request_budget() {
        for (int i = 0; i < CategoryRuleService.MAX_REGEX_RULES_PER_USER; i++) {
            rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "^upi/(?:[a-z]+ )?merchant" + i + "/", "C" + i, null));
        }
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "swiggy", "Food", 900));
        BoundedRegex.Budget budget = BoundedRegex.Budget.forRequest();
        RuleSet ruleSet = rules.service.ruleSet(user, budget);
        String description = "UPI/SWIGGY BANGALORE/UPI600000000001/PAYMENT FOR ORDER";

        for (int row = 0; row < 5_000; row++) {
            assertThat(ruleSet.match(description)).map(CategorySuggestion::category).contains("Food");
        }
        assertThat(budget.requestExhausted()).isFalse();
    }

    // ---------------------------------------------------------------- regex rule cap

    @Test
    void at_most_25_regex_rules_per_user_while_other_rule_types_are_unaffected() {
        RuleView first = null;
        for (int i = 0; i < 25; i++) {
            RuleView created = rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "^m" + i + "x", "C", null));
            first = first == null ? created : first;
        }

        assertThatThrownBy(() -> rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "^one more", "C", null)))
                .isInstanceOf(DomainValidationException.class)
                .hasMessage("At most 25 regex rules are allowed.");
        assertThat(rules.rows).hasSize(25);

        assertThat(rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "one more", "C", null))).isNotNull();
        assertThat(rules.service.create(UUID.randomUUID(), new CreateRule(RuleMatchType.REGEX, "^one more", "C", null)))
                .as("the cap is per user").isNotNull();

        rules.service.delete(user, first.id());
        assertThat(rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "^one more", "C", null))).isNotNull();
        assertThat(rules.service.list(user).stream().filter(rule -> rule.matchType() == RuleMatchType.REGEX))
                .hasSize(25);
    }
}
