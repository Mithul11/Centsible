package com.centsible.core.categorization;

import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.ledger.TransactionLabels;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A user's categorization rules: create, list, delete, and the upsert behind "a correction creates a rule".
 * Rules are evaluated lowest priority first, then newest first, so a fresh correction beats an older rule of
 * the same priority.
 */
@Service
public class CategoryRuleService {

    public static final int MAX_RULES_PER_USER = 500;
    /** REGEX rules are far costlier to evaluate than the other types, so far fewer are allowed. */
    public static final int MAX_REGEX_RULES_PER_USER = 25;
    public static final int DEFAULT_PRIORITY = 100;
    public static final int MIN_PRIORITY = 0;
    public static final int MAX_PRIORITY = 1000;
    static final int MIN_CONTAINS_LENGTH = 2;

    private final CategoryRuleRepository rules;
    private final Clock clock;

    public CategoryRuleService(CategoryRuleRepository rules, Clock clock) {
        this.rules = rules;
        this.clock = clock;
    }

    /** A rule as shown to its owner. */
    public record RuleView(UUID id, RuleMatchType matchType, String pattern, String category, int priority,
                           RuleOrigin origin, Instant createdAt, long version) {
        static RuleView of(CategoryRule rule) {
            return new RuleView(rule.getId(), rule.getMatchType(), rule.getPattern(), rule.getCategory(),
                    rule.getPriority(), rule.getOrigin(), rule.getCreatedAt(), rule.getVersion());
        }
    }

    /** @param priority optional; {@link #DEFAULT_PRIORITY} when null */
    public record CreateRule(RuleMatchType matchType, String pattern, String category, Integer priority) {
    }

    @Transactional(readOnly = true)
    public List<RuleView> list(UUID userId) {
        return rules.findByUserIdOrderByPriorityAscCreatedAtDescIdAsc(userId).stream().map(RuleView::of).toList();
    }

    @Transactional
    public RuleView create(UUID userId, CreateRule command) {
        Objects.requireNonNull(userId, "userId");
        RuleMatchType type = command.matchType() == null ? RuleMatchType.CONTAINS : command.matchType();
        String pattern = requirePattern(type, command.pattern());
        String category = requireCategory(command.category());
        int priority = command.priority() == null ? DEFAULT_PRIORITY : command.priority();
        if (priority < MIN_PRIORITY || priority > MAX_PRIORITY) {
            throw new DomainValidationException("priority must be between " + MIN_PRIORITY + " and " + MAX_PRIORITY + ".");
        }
        if (rules.findFirstByUserIdAndMatchTypeAndPatternIgnoreCase(userId, type, pattern).isPresent()) {
            throw new ConflictException("A rule with this pattern already exists.");
        }
        if (type == RuleMatchType.REGEX && regexRuleCount(userId) >= MAX_REGEX_RULES_PER_USER) {
            throw new DomainValidationException("At most " + MAX_REGEX_RULES_PER_USER + " regex rules are allowed.");
        }
        return RuleView.of(insert(new CategoryRule(UUID.randomUUID(), userId, type, pattern, category, priority,
                RuleOrigin.USER, now())));
    }

    @Transactional
    public void delete(UUID userId, UUID ruleId) {
        CategoryRule rule = rules.findByIdAndUserId(ruleId, userId).orElseThrow(() -> new NotFoundException("Rule"));
        rules.delete(rule);
    }

    /**
     * Records a user's correction as a CONTAINS rule for {@code merchantKey}: updates the category of an existing
     * rule with that pattern, or creates one. Joins the caller's transaction.
     */
    @Transactional
    public RuleView upsertFromCorrection(UUID userId, String merchantKey, String category) {
        String pattern = requirePattern(RuleMatchType.CONTAINS, merchantKey);
        String normalizedCategory = requireCategory(category);
        Optional<CategoryRule> existing =
                rules.findFirstByUserIdAndMatchTypeAndPatternIgnoreCase(userId, RuleMatchType.CONTAINS, pattern);
        if (existing.isPresent()) {
            CategoryRule rule = existing.get();
            rule.changeCategory(normalizedCategory);
            return RuleView.of(rules.saveAndFlush(rule));
        }
        return RuleView.of(insert(new CategoryRule(UUID.randomUUID(), userId, RuleMatchType.CONTAINS, pattern,
                normalizedCategory, DEFAULT_PRIORITY, RuleOrigin.CORRECTION, now())));
    }

    /**
     * The user's rules compiled once, for categorising the rows of one request. The rule set carries that request's
     * regex read budget, so build a new one per request.
     */
    @Transactional(readOnly = true)
    public RuleSet ruleSet(UUID userId) {
        return ruleSet(userId, BoundedRegex.Budget.forRequest());
    }

    RuleSet ruleSet(UUID userId, BoundedRegex.Budget regexBudget) {
        List<RuleSet.Compiled> compiled = new ArrayList<>();
        for (CategoryRule rule : rules.findByUserIdOrderByPriorityAscCreatedAtDescIdAsc(userId)) {
            Pattern regex = rule.getMatchType() == RuleMatchType.REGEX ? BoundedRegex.compile(rule.getPattern()) : null;
            compiled.add(new RuleSet.Compiled(rule.getId(), rule.getMatchType(),
                    rule.getPattern().toLowerCase(Locale.ROOT), regex, rule.getCategory()));
        }
        return new RuleSet(compiled, regexBudget);
    }

    private long regexRuleCount(UUID userId) {
        return rules.findByUserIdOrderByPriorityAscCreatedAtDescIdAsc(userId).stream()
                .filter(rule -> rule.getMatchType() == RuleMatchType.REGEX)
                .count();
    }

    private CategoryRule insert(CategoryRule rule) {
        if (rules.countByUserId(rule.getUserId()) >= MAX_RULES_PER_USER) {
            throw new DomainValidationException("At most " + MAX_RULES_PER_USER + " rules are allowed.");
        }
        try {
            return rules.saveAndFlush(rule);
        } catch (DataIntegrityViolationException concurrentDuplicate) {
            throw new ConflictException("A rule with this pattern already exists.");
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static String requirePattern(RuleMatchType type, String pattern) {
        String trimmed = pattern == null ? "" : pattern.strip();
        if (trimmed.length() < MIN_CONTAINS_LENGTH) {
            throw new DomainValidationException("pattern must be at least " + MIN_CONTAINS_LENGTH + " characters.");
        }
        if (trimmed.length() > BoundedRegex.MAX_PATTERN_LENGTH) {
            throw new DomainValidationException("pattern must be at most " + BoundedRegex.MAX_PATTERN_LENGTH
                    + " characters.");
        }
        if (type == RuleMatchType.REGEX) {
            BoundedRegex.compile(trimmed);
        }
        return trimmed;
    }

    private static String requireCategory(String category) {
        String normalized = TransactionLabels.category(category);
        if (normalized == null) {
            throw new DomainValidationException("category is required.");
        }
        return normalized;
    }

    /**
     * Compiled rules in evaluation order. First match wins. Regex rules share one read budget per row and one per
     * request (see {@link BoundedRegex}); when it is spent they stop matching and the other rules still apply.
     * Not thread-safe: use one instance per request.
     */
    public static final class RuleSet {

        record Compiled(UUID id, RuleMatchType type, String lowerPattern, Pattern regex, String category) {
        }

        private final List<Compiled> compiled;
        private final BoundedRegex.Budget regexBudget;

        RuleSet(List<Compiled> compiled, BoundedRegex.Budget regexBudget) {
            this.compiled = List.copyOf(compiled);
            this.regexBudget = Objects.requireNonNull(regexBudget, "regexBudget");
        }

        public Optional<CategorySuggestion> match(String description) {
            if (description == null || description.isBlank()) {
                return Optional.empty();
            }
            String lower = description.toLowerCase(Locale.ROOT);
            regexBudget.startRow();
            for (Compiled rule : compiled) {
                boolean hit = rule.type() == RuleMatchType.REGEX
                        ? BoundedRegex.find(rule.regex(), description, regexBudget)
                        : lower.contains(rule.lowerPattern());
                if (hit) {
                    return Optional.of(new CategorySuggestion(rule.category(), CategorySuggestion.Source.RULE,
                            rule.id()));
                }
            }
            return Optional.empty();
        }
    }
}
