package com.centsible.core.categorization;

import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Rule services over an in-memory table that mimics {@code ux_category_rule_user_pattern}. The clock ticks one
 * second per read so "newest first" ordering is deterministic.
 */
public final class InMemoryCategoryRules {

    public final Map<UUID, CategoryRule> rows = new LinkedHashMap<>();
    public final CategoryRuleRepository repository = mock(CategoryRuleRepository.class);
    public final CategoryRuleService service;

    public InMemoryCategoryRules() {
        stub();
        service = new CategoryRuleService(repository, new TickingClock(Instant.parse("2026-03-01T00:00:00Z")));
    }

    /** A categorization service with no agent fallback registered. */
    public CategorizationService categorization() {
        return new CategorizationService(service, new StaticListableBeanFactory().getBeanProvider(CategorizerFallback.class));
    }

    /** A categorization service with {@code fallback} registered as the agent seam. */
    public CategorizationService categorization(CategorizerFallback fallback) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("categorizerAgent", fallback);
        return new CategorizationService(service, beans.getBeanProvider(CategorizerFallback.class));
    }

    private void stub() {
        when(repository.saveAndFlush(any(CategoryRule.class))).thenAnswer(invocation -> {
            CategoryRule rule = invocation.getArgument(0);
            boolean duplicate = rows.values().stream().anyMatch(other -> !other.getId().equals(rule.getId())
                    && other.getUserId().equals(rule.getUserId()) && other.getMatchType() == rule.getMatchType()
                    && other.getPattern().toLowerCase(Locale.ROOT).equals(rule.getPattern().toLowerCase(Locale.ROOT)));
            if (duplicate) {
                throw new DataIntegrityViolationException("ux_category_rule_user_pattern");
            }
            rows.put(rule.getId(), rule);
            return rule;
        });
        when(repository.findByUserIdOrderByPriorityAscCreatedAtDescIdAsc(any())).thenAnswer(invocation ->
                rows.values().stream()
                        .filter(rule -> rule.getUserId().equals(invocation.getArgument(0)))
                        .sorted(Comparator.comparingInt(CategoryRule::getPriority)
                                .thenComparing(CategoryRule::getCreatedAt, Comparator.reverseOrder())
                                .thenComparing(CategoryRule::getId))
                        .toList());
        when(repository.findByIdAndUserId(any(), any())).thenAnswer(invocation -> Optional
                .ofNullable(rows.get(invocation.<UUID>getArgument(0)))
                .filter(rule -> rule.getUserId().equals(invocation.getArgument(1))));
        when(repository.findFirstByUserIdAndMatchTypeAndPatternIgnoreCase(any(), any(), any())).thenAnswer(invocation ->
                rows.values().stream()
                        .filter(rule -> rule.getUserId().equals(invocation.getArgument(0)))
                        .filter(rule -> rule.getMatchType() == invocation.getArgument(1))
                        .filter(rule -> rule.getPattern().equalsIgnoreCase(invocation.getArgument(2)))
                        .findFirst());
        when(repository.countByUserId(any())).thenAnswer(invocation -> rows.values().stream()
                .filter(rule -> rule.getUserId().equals(invocation.getArgument(0))).count());
        doAnswer(invocation -> rows.remove(invocation.<CategoryRule>getArgument(0).getId()))
                .when(repository).delete(any(CategoryRule.class));
    }

    private static final class TickingClock extends Clock {
        private final AtomicLong seconds;

        TickingClock(Instant start) {
            this.seconds = new AtomicLong(start.getEpochSecond());
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochSecond(seconds.getAndIncrement());
        }
    }
}
