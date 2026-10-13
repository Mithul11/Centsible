package com.centsible.core.categorization;

import java.util.Optional;
import java.util.UUID;

/**
 * The seam for the categorizer agent (build step 5). Consulted only when none of the user's rules match.
 *
 * <p>An implementation lives outside core (it must go through the tools layer and the guardrails) and returns a
 * suggestion only; nothing is written. When no bean implements this interface, unmatched rows stay
 * uncategorised.
 */
public interface CategorizerFallback {

    Optional<CategorySuggestion> suggest(UUID userId, CategorizationInput input);
}
