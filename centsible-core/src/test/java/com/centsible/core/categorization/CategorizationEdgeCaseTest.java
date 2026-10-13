package com.centsible.core.categorization;

import com.centsible.core.categorization.CategoryCorrectionService.Correction;
import com.centsible.core.categorization.CategoryRuleService.CreateRule;
import com.centsible.core.categorization.CategoryRuleService.RuleView;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.ledger.Account;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.InMemoryLedger;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Rule precedence, corrections that teach rules (exactly one, per user, all-or-nothing), the rule cap, and
 * user-supplied regular expressions that would backtrack catastrophically.
 */
class CategorizationEdgeCaseTest {

    private final InMemoryCategoryRules rules = new InMemoryCategoryRules();
    private final InMemoryLedger ledger = new InMemoryLedger();
    private final CategoryCorrectionService corrections =
            new CategoryCorrectionService(ledger.transactionService, rules.service);

    private final UUID user = UUID.randomUUID();
    private final UUID otherUser = UUID.randomUUID();

    // ---------------------------------------------------------------- precedence

    @Test
    void an_older_rule_with_a_lower_priority_beats_a_newer_default_rule() {
        RuleView urgent = rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "swiggy", "Food", 10));
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "instamart", "Groceries", null));

        assertThat(suggest(user, "UPI/SWIGGY INSTAMART/swiggy.demo@okdemo"))
                .contains(new CategorySuggestion("Food", CategorySuggestion.Source.RULE, urgent.id()));
    }

    @Test
    void among_equal_priorities_the_newest_rule_wins_even_if_it_is_less_specific() {
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "swiggy instamart", "Groceries", null));
        RuleView newer = rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "swiggy", "Food", null));

        // Documented order is priority, then newest first; specificity is not considered.
        assertThat(suggest(user, "SWIGGY INSTAMART ORDER")).map(CategorySuggestion::ruleId).contains(newer.id());
    }

    @Test
    void contains_and_regex_rules_ignore_case_and_blank_descriptions_match_nothing() {
        rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "^upi/.*zomato", "Food", null));
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "  NetFlix  ", "Subscriptions", null));

        assertThat(suggest(user, "UPI/700000000001/ZOMATO/zomato.demo@okdemo")).map(CategorySuggestion::category)
                .contains("Food");
        assertThat(suggest(user, "netflix demo subscription")).map(CategorySuggestion::category)
                .contains("Subscriptions");
        assertThat(rules.service.list(user)).extracting(RuleView::pattern).contains("NetFlix");
        assertThat(suggest(user, null)).isEmpty();
        assertThat(suggest(user, "   ")).isEmpty();
    }

    // ---------------------------------------------------------------- corrections

    @Test
    void repeated_corrections_for_one_merchant_leave_exactly_one_rule_with_the_latest_category() {
        Account bank = ledger.givenAccount(user, AccountType.BANK);
        UUID first = record(user, bank, "k1", "UPI/600000000001/SWIGGY/swiggy.demo@okdemo");
        UUID second = record(user, bank, "k2", "UPI/600000000009/SWIGGY/swiggy.demo@okdemo");

        corrections.correct(user, first, 0, "Food", true);
        Correction latest = corrections.correct(user, second, 0, "Eating out", true);

        assertThat(rules.service.list(user)).singleElement().satisfies(rule -> {
            assertThat(rule.pattern()).isEqualTo("SWIGGY");
            assertThat(rule.category()).isEqualTo("Eating out");
            assertThat(rule.origin()).isEqualTo(RuleOrigin.CORRECTION);
            assertThat(rule.id()).isEqualTo(latest.rule().id());
        });
    }

    @Test
    void a_correction_updates_a_users_own_rule_for_the_same_merchant_instead_of_adding_one() {
        RuleView mine = rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "swiggy", "Food", null));
        Account bank = ledger.givenAccount(user, AccountType.BANK);
        UUID txn = record(user, bank, "k1", "UPI/600000000001/SWIGGY/swiggy.demo@okdemo");

        Correction correction = corrections.correct(user, txn, 0, "Eating out", true);

        assertThat(correction.rule().id()).isEqualTo(mine.id());
        assertThat(rules.service.list(user)).singleElement()
                .satisfies(rule -> assertThat(rule.category()).isEqualTo("Eating out"));
    }

    @Test
    void a_correction_teaches_only_the_correcting_user() {
        Account bank = ledger.givenAccount(user, AccountType.BANK);
        UUID txn = record(user, bank, "k1", "POS DEMO BIGBASKET BENGALURU");

        corrections.correct(user, txn, 0, "Groceries", true);

        assertThat(suggest(user, "BIGBASKET DEMO ORDER")).map(CategorySuggestion::category).contains("Groceries");
        assertThat(suggest(otherUser, "BIGBASKET DEMO ORDER")).isEmpty();
        assertThat(rules.service.list(otherUser)).isEmpty();
    }

    @Test
    void no_rule_is_created_when_not_requested_or_when_there_is_no_merchant_word() {
        Account bank = ledger.givenAccount(user, AccountType.BANK);
        UUID named = record(user, bank, "k1", "NETFLIX DEMO SUBSCRIPTION");
        UUID numeric = record(user, bank, "k2", "UPI/123/456");

        Correction withoutRule = corrections.correct(user, named, 0, "Subscriptions", false);
        Correction noMerchant = corrections.correct(user, numeric, 0, "Transfers", true);

        assertThat(withoutRule.transaction().category()).isEqualTo("Subscriptions");
        assertThat(withoutRule.rule()).isNull();
        assertThat(noMerchant.transaction().category()).isEqualTo("Transfers");
        assertThat(noMerchant.rule()).isNull();
        assertThat(rules.rows).isEmpty();
    }

    @Test
    void correcting_another_users_transaction_is_not_found_and_teaches_nothing() {
        Account bank = ledger.givenAccount(user, AccountType.BANK);
        UUID txn = record(user, bank, "k1", "UPI/600000000001/SWIGGY/swiggy.demo@okdemo");

        assertThatThrownBy(() -> corrections.correct(otherUser, txn, 0, "Mine now", true))
                .isInstanceOf(NotFoundException.class);
        assertThat(rules.rows).isEmpty();
        assertThat(ledger.transactionService.get(user, txn).category()).isNull();
    }

    @Test
    void a_stale_version_is_a_conflict_and_creates_no_rule() {
        Account bank = ledger.givenAccount(user, AccountType.BANK);
        UUID txn = record(user, bank, "k1", "UPI/600000000001/SWIGGY/swiggy.demo@okdemo");
        long staleVersion = ledger.transactionService.get(user, txn).version() + 1;

        assertThatThrownBy(() -> corrections.correct(user, txn, staleVersion, "Eating out", true))
                .isInstanceOf(ConflictException.class);
        assertThat(rules.rows).isEmpty();
        assertThat(ledger.transactionService.get(user, txn).category()).isNull();
    }

    @Test
    void a_blank_category_is_rejected_before_anything_changes() {
        Account bank = ledger.givenAccount(user, AccountType.BANK);
        UUID txn = record(user, bank, "k1", "NETFLIX DEMO SUBSCRIPTION");

        assertThatThrownBy(() -> corrections.correct(user, txn, 0, "   ", true))
                .isInstanceOf(DomainValidationException.class);
        assertThat(rules.rows).isEmpty();
        assertThat(ledger.transactionService.get(user, txn).version()).isZero();
    }

    // ---------------------------------------------------------------- cap

    @Test
    void the_rule_cap_blocks_new_rules_but_not_updates_from_corrections() {
        for (int i = 0; i < CategoryRuleService.MAX_RULES_PER_USER; i++) {
            rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "merchant" + i, "C", null));
        }

        assertThatThrownBy(() -> rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "one more", "C", null)))
                .isInstanceOf(DomainValidationException.class).hasMessage("At most 500 rules are allowed.");
        assertThatThrownBy(() -> rules.service.upsertFromCorrection(user, "NEWMERCHANT", "C"))
                .isInstanceOf(DomainValidationException.class);
        assertThat(rules.service.upsertFromCorrection(user, "MERCHANT7", "Updated").category()).isEqualTo("Updated");
        assertThat(rules.service.create(otherUser, new CreateRule(null, "one more", "C", null))).isNotNull();
        assertThat(rules.service.list(user)).hasSize(CategoryRuleService.MAX_RULES_PER_USER);
    }

    // ---------------------------------------------------------------- regex safety

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"(a+)+$", "(a|aa)+$", "^(a|a)*$", "^(a+)+b", "(\\w+\\s?)+$", "((a*)*)*b"})
    void catastrophic_patterns_give_up_quickly_and_later_rules_still_apply(String regex) {
        rules.service.create(user, new CreateRule(RuleMatchType.REGEX, regex, "Never", 1));
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "aaaa", "Fallback", 500));
        String hostile = "a".repeat(500) + "!";

        long start = System.nanoTime();
        Optional<CategorySuggestion> result = suggest(user, hostile);
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertThat(result).map(CategorySuggestion::category).contains("Fallback");
        assertThat(elapsedMillis).isLessThan(2_000);
    }

    @Test
    void the_read_budget_is_large_enough_for_ordinary_patterns_on_the_longest_description() {
        String longest = "x".repeat(490) + " SWIGGY";
        assertThat(longest).hasSize(497);

        assertThat(BoundedRegex.find(BoundedRegex.compile("\\bswiggy\\b"), longest)).isTrue();
        assertThat(BoundedRegex.find(BoundedRegex.compile("^x+\\s+swig+y$"), longest)).isTrue();
    }

    @Test
    void pattern_length_limits_are_exact() {
        rules.service.create(user, new CreateRule(RuleMatchType.REGEX, "a".repeat(BoundedRegex.MAX_PATTERN_LENGTH),
                "Long", null));

        assertThatThrownBy(() -> rules.service.create(user, new CreateRule(RuleMatchType.REGEX,
                "b".repeat(BoundedRegex.MAX_PATTERN_LENGTH + 1), "Long", null)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, " a ", "X", null)))
                .isInstanceOf(DomainValidationException.class);
    }

    // ---------------------------------------------------------------- merchant keys

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', nullValues = "null", textBlock = """
            UPI/NEFT/IMPS/REF                          | null
            OK GO                                      | null
            ..AMAZON.. DEMO                            | AMAZON
            NEFT CR-600000000001-ACMEDEMO               | ACMEDEMO
            pay@okdemo SWIGGY                          | SWIGGY
            ''                                         | null
            """)
    void merchant_key_edge_cases(String description, String expected) {
        assertThat(MerchantKeys.of(description)).isEqualTo(expected);
    }

    @Test
    void merchant_key_is_capped_at_sixty_characters() {
        assertThat(MerchantKeys.of("Q".repeat(80))).isEqualTo("Q".repeat(60));
        assertThat(MerchantKeys.of(null)).isNull();
    }

    // ---------------------------------------------------------------- helpers

    private UUID record(UUID owner, Account account, String key, String description) {
        return ledger.transactionService.record(owner, IdempotencyKey.of(key), new RecordTransaction(
                TransactionKind.EXPENSE, account.getId(), null, Money.inr("100"), LocalDate.of(2026, 3, 3),
                description, null, List.of(), List.of())).value().id();
    }

    private Optional<CategorySuggestion> suggest(UUID owner, String description) {
        return rules.categorization().forUser(owner)
                .suggest(new CategorizationInput(description, TransactionDirection.DEBIT, Money.inr("100")));
    }
}
