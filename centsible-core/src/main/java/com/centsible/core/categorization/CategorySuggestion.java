package com.centsible.core.categorization;

import java.util.UUID;

/**
 * A proposed category for a row. Only a suggestion: the preview shows it and the user confirms it.
 *
 * @param ruleId the matching rule when {@code source} is {@link Source#RULE}; null otherwise
 */
public record CategorySuggestion(String category, Source source, UUID ruleId) {

    public enum Source {
        /** One of the user's own rules matched. */
        RULE,
        /** The categorizer agent (step 5) proposed it. */
        AGENT
    }
}
