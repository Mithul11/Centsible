package com.centsible.core.categorization;

import com.centsible.core.categorization.CategoryRuleService.CreateRule;
import com.centsible.core.categorization.CategoryRuleService.RuleView;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CategorizationTest {

    private final InMemoryCategoryRules rules = new InMemoryCategoryRules();
    private final UUID user = UUID.randomUUID();
    private final UUID otherUser = UUID.randomUUID();

    @Test
    void lower_priority_wins_then_the_newest_rule() {
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "swiggy", "Food delivery", 100));
        RuleView newer = rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "^upi/.*swig", "Eating out", 100));

        assertThat(suggest(user, "UPI/600000000001/SWIGGY/swiggy.demo@okdemo"))
                .contains(new CategorySuggestion("Eating out", CategorySuggestion.Source.RULE, newer.id()));

        RuleView urgent = rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "600000000001", "Refunds", 5));
        assertThat(suggest(user, "UPI/600000000001/SWIGGY/swiggy.demo@okdemo"))
                .contains(new CategorySuggestion("Refunds", CategorySuggestion.Source.RULE, urgent.id()));
    }

    @Test
    void rules_are_per_user() {
        rules.service.create(user, new CreateRule(null, "netflix", "Subscriptions", null));

        assertThat(suggest(user, "NETFLIX DEMO SUBSCRIPTION")).map(CategorySuggestion::category).contains("Subscriptions");
        assertThat(suggest(otherUser, "NETFLIX DEMO SUBSCRIPTION")).isEmpty();
        UUID ruleId = rules.service.list(user).get(0).id();
        assertThatThrownBy(() -> rules.service.delete(otherUser, ruleId)).isInstanceOf(NotFoundException.class);
        rules.service.delete(user, ruleId);
        assertThat(rules.service.list(user)).isEmpty();
    }

    @Test
    void correction_upsert_creates_then_updates_one_rule() {
        RuleView created = rules.service.upsertFromCorrection(user, "SWIGGY", "Food");
        RuleView updated = rules.service.upsertFromCorrection(user, "swiggy", "Eating out");

        assertThat(created.origin()).isEqualTo(RuleOrigin.CORRECTION);
        assertThat(updated.id()).isEqualTo(created.id());
        assertThat(rules.service.list(user)).singleElement()
                .satisfies(rule -> assertThat(rule.category()).isEqualTo("Eating out"));
    }

    @Test
    void invalid_rules_are_rejected() {
        assertThatThrownBy(() -> rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "([a-", "X", null)))
                .isInstanceOf(DomainValidationException.class).hasMessageContaining("regular expression");
        assertThatThrownBy(() -> rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "a", "X", null)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "abc", " ", null)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "abc", "X", 1001)))
                .isInstanceOf(DomainValidationException.class);
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "abc", "X", null));
        assertThatThrownBy(() -> rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "ABC", "Y", null)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void catastrophic_regex_gives_up_instead_of_hanging() {
        rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "(a+)+$", "Never", null));

        long start = System.nanoTime();
        assertThat(suggest(user, "a".repeat(40) + "!")).isEmpty();
        assertThat(System.nanoTime() - start).isLessThan(5_000_000_000L);
    }

    @Test
    void agent_fallback_is_used_only_when_no_rule_matches() {
        AtomicInteger calls = new AtomicInteger();
        CategorizerFallback agent = (userId, input) -> {
            calls.incrementAndGet();
            return Optional.of(new CategorySuggestion("Transport", CategorySuggestion.Source.AGENT, null));
        };
        rules.service.create(user, new CreateRule(null, "swiggy", "Food", null));
        CategorizationService.Categorizer categorizer = rules.categorization(agent).forUser(user);

        assertThat(categorizer.suggest(input("UPI SWIGGY"))).map(CategorySuggestion::category).contains("Food");
        assertThat(calls).hasValue(0);
        assertThat(categorizer.suggest(input("UBER DEMO TRIP"))).map(CategorySuggestion::source)
                .contains(CategorySuggestion.Source.AGENT);
        assertThat(calls).hasValue(1);
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', nullValues = "null", textBlock = """
            UPI/600000000001/SWIGGY/swiggy.demo@okdemo   | SWIGGY
            NEFT CR-ACME DEMO SOFTWARE PVT LTD-SALARY     | ACME
            ACH DR-NORTHWIND DEMO FINANCE-LOAN EMI        | NORTHWIND
            POS DEMO BIGBASKET BENGALURU                  | BIGBASKET
            UPI-ZOMATO-zomato.demo@okdemo-700000000001    | ZOMATO
            auto                                          | AUTO
            UPI/123/456                                   | null
            """)
    void merchant_key_skips_payment_noise(String description, String expected) {
        assertThat(MerchantKeys.of(description)).isEqualTo(expected);
    }

    private Optional<CategorySuggestion> suggest(UUID userId, String description) {
        return rules.categorization().forUser(userId).suggest(input(description));
    }

    private static com.centsible.core.categorization.CategorizationInput input(String description) {
        return new CategorizationInput(description, TransactionDirection.DEBIT, Money.inr("100"));
    }
}
