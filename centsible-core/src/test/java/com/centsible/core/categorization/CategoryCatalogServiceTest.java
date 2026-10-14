package com.centsible.core.categorization;

import com.centsible.core.ledger.LedgerTransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@link CategoryCatalogService}: a case-insensitive union of rule, transaction and split categories. */
class CategoryCatalogServiceTest {

    private static final UUID USER = new UUID(1, 1);

    private final LedgerTransactionRepository transactions = mock(LedgerTransactionRepository.class);
    private final CategoryRuleRepository rules = mock(CategoryRuleRepository.class);
    private final CategoryCatalogService service = new CategoryCatalogService(transactions, rules);

    @Test
    void merges_the_three_sources_case_insensitively_with_rule_spelling_first() {
        when(rules.findDistinctCategories(eq(USER), any(Pageable.class))).thenReturn(List.of("Food", "Rent"));
        when(transactions.findDistinctCategories(eq(USER), any(Pageable.class)))
                .thenReturn(List.of("FOOD", "Travel", "fuel"));
        when(transactions.findDistinctSplitCategories(eq(USER), any(Pageable.class)))
                .thenReturn(List.of("rent", "Gifts", " "));

        assertThat(service.categories(USER)).containsExactly("Food", "fuel", "Gifts", "Rent", "Travel");
    }

    @Test
    void every_query_is_scoped_to_the_user_and_bounded() {
        when(rules.findDistinctCategories(eq(USER), any(Pageable.class))).thenReturn(List.of());
        when(transactions.findDistinctCategories(eq(USER), any(Pageable.class))).thenReturn(List.of());
        when(transactions.findDistinctSplitCategories(eq(USER), any(Pageable.class))).thenReturn(List.of());

        assertThat(service.categories(USER)).isEmpty();

        Pageable expected = org.springframework.data.domain.PageRequest.of(0, CategoryCatalogService.MAX_CATEGORIES);
        verify(rules).findDistinctCategories(USER, expected);
        verify(transactions).findDistinctCategories(USER, expected);
        verify(transactions).findDistinctSplitCategories(USER, expected);
    }

    @Test
    void the_result_is_capped() {
        List<String> many = new ArrayList<>(IntStream.range(0, 600).mapToObj(i -> String.format("c%03d", i)).toList());
        List<String> merged = CategoryCatalogService.merge(List.of(many.subList(0, 300), many.subList(300, 600)));
        assertThat(merged).hasSize(CategoryCatalogService.MAX_CATEGORIES).startsWith("c000").endsWith("c499");
    }
}
