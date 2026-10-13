package com.centsible.core.categorization;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}. */
public interface CategoryRuleRepository extends JpaRepository<CategoryRule, UUID> {

    /** Evaluation order: lower priority first, then the most recently created. */
    List<CategoryRule> findByUserIdOrderByPriorityAscCreatedAtDescIdAsc(UUID userId);

    Optional<CategoryRule> findByIdAndUserId(UUID id, UUID userId);

    Optional<CategoryRule> findFirstByUserIdAndMatchTypeAndPatternIgnoreCase(UUID userId, RuleMatchType matchType,
                                                                            String pattern);

    long countByUserId(UUID userId);
}
