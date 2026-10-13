package com.centsible.core.categorization;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * Suggests categories: the user's own rules first, then the {@link CategorizerFallback} (the categorizer agent,
 * added in step 5) if one is registered. Suggestions only; nothing is written here.
 */
@Service
public class CategorizationService {

    private final CategoryRuleService rules;
    private final ObjectProvider<CategorizerFallback> fallback;

    public CategorizationService(CategoryRuleService rules, ObjectProvider<CategorizerFallback> fallback) {
        this.rules = rules;
        this.fallback = fallback;
    }

    /** A categorizer for one user's batch of rows; loads and compiles the rules once. */
    public Categorizer forUser(UUID userId) {
        CategoryRuleService.RuleSet ruleSet = rules.ruleSet(userId);
        CategorizerFallback agent = fallback.getIfUnique();
        return input -> {
            Optional<CategorySuggestion> byRule = ruleSet.match(input.description());
            if (byRule.isPresent() || agent == null) {
                return byRule;
            }
            return agent.suggest(userId, input);
        };
    }

    /** Categorises rows for one user. */
    @FunctionalInterface
    public interface Categorizer {
        Optional<CategorySuggestion> suggest(CategorizationInput input);
    }
}
