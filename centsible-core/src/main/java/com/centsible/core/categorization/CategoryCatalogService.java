package com.centsible.core.categorization;

import com.centsible.core.ledger.LedgerTransactionRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The categories a user has used, for autocomplete: the distinct categories of their transactions, transaction
 * splits and categorization rules. Only the requesting user's rows are read.
 *
 * <p>Categories are compared case-insensitively ({@code Food} and {@code food} are one entry). When spellings differ,
 * a rule's spelling wins over a transaction's, which wins over a split's; within one source the alphabetically first
 * spelling wins. The result is sorted case-insensitively and capped at {@link #MAX_CATEGORIES}.
 */
@Service
public class CategoryCatalogService {

    public static final int MAX_CATEGORIES = 500;

    private static final Pageable LIMIT = PageRequest.of(0, MAX_CATEGORIES);

    private final LedgerTransactionRepository transactions;
    private final CategoryRuleRepository rules;

    public CategoryCatalogService(LedgerTransactionRepository transactions, CategoryRuleRepository rules) {
        this.transactions = transactions;
        this.rules = rules;
    }

    @Transactional(readOnly = true)
    public List<String> categories(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return merge(List.of(rules.findDistinctCategories(userId, LIMIT),
                transactions.findDistinctCategories(userId, LIMIT),
                transactions.findDistinctSplitCategories(userId, LIMIT)));
    }

    /** Case-insensitive union, earlier sources winning on spelling; blanks dropped; sorted; capped. */
    static List<String> merge(List<List<String>> sources) {
        Map<String, String> byKey = new TreeMap<>();
        for (List<String> source : sources) {
            for (String category : source) {
                if (category == null || category.isBlank()) {
                    continue;
                }
                String trimmed = category.strip();
                byKey.putIfAbsent(trimmed.toLowerCase(Locale.ROOT), trimmed);
            }
        }
        List<String> merged = new ArrayList<>(byKey.values());
        return merged.size() > MAX_CATEGORIES ? List.copyOf(merged.subList(0, MAX_CATEGORIES)) : List.copyOf(merged);
    }
}
