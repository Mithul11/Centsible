package com.centsible.core.budget;

import com.centsible.core.ledger.SplitLine;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CategorySpendingEdgeCaseTest {

    private static TransactionView expense(String amount, String category, List<SplitLine> splits) {
        return new TransactionView(UUID.randomUUID(), TransactionKind.EXPENSE, UUID.randomUUID(), null,
                Money.inr(amount), LocalDate.of(2026, 10, 31), "x", category, List.of(), splits, null, null,
                Instant.EPOCH, Instant.EPOCH, 0);
    }

    private static SplitLine split(String amount, String category) {
        return new SplitLine(Money.inr(amount), category, null);
    }

    @Test
    void split_categories_merge_case_insensitively_with_unsplit_ones() {
        // FOOD 250.25 + split " food " 100 + split "Food" 50 = 400.25; Travel 600 (splits 100 + 600 + 50 = 750)
        Map<String, Money> totals = CategorySpending.byCategory(List.of(
                expense("250.25", "FOOD", List.of()),
                expense("750", "Mixed", List.of(split("100", " food "), split("600", "Travel"), split("50", "Food")))),
                Money.INR);
        assertThat(totals).containsOnlyKeys("food", "travel");
        assertThat(totals.get("food")).isEqualTo(Money.inr("400.25"));
        assertThat(totals.get("travel")).isEqualTo(Money.inr("600"));
    }

    @Test
    void null_or_empty_splits_count_the_whole_amount_under_the_category() {
        Map<String, Money> totals = CategorySpending.byCategory(List.of(
                expense("100", "Fuel", null),
                expense("50.5", "fuel", List.of())), Money.INR);
        assertThat(totals.get("fuel")).isEqualTo(Money.inr("150.50"));
    }

    @Test
    void blank_categories_and_uncategorised_split_lines_are_left_out() {
        // As implemented: a split line without a category is not counted at all (not under the parent either).
        Map<String, Money> totals = CategorySpending.byCategory(List.of(
                expense("10", "   ", List.of()),
                expense("300", "Shopping", List.of(split("200", "Clothes"), split("100", null)))), Money.INR);
        assertThat(totals).containsOnlyKeys("clothes");
        assertThat(totals.get("clothes")).isEqualTo(Money.inr("200"));
    }

    @Test
    void no_expenses_gives_an_empty_map() {
        assertThat(CategorySpending.byCategory(List.of(), Money.INR)).isEmpty();
    }

    @Test
    void key_normalises_case_and_whitespace_with_the_root_locale() {
        assertThat(CategorySpending.key("  INTERNET  ")).isEqualTo("internet");
        assertThat(CategorySpending.key(null)).isNull();
        assertThat(CategorySpending.key("   ")).isEmpty();
    }
}
