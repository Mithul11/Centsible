package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Boundary cases for splits, tags and text beyond {@link TransactionLabelsTest}. */
class TransactionLabelsEdgeCaseTest {

    @Test
    void splits_one_paisa_over_the_parent_are_rejected() {
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("1000.00"), List.of(
                new SplitLine(Money.inr("700.00"), "Groceries", null),
                new SplitLine(Money.inr("300.01"), "Household", null))))
                .isInstanceOf(DomainValidationException.class)
                .hasMessage("Splits sum to 1000.01 but the transaction amount is 1000.00.");
    }

    @Test
    void splits_one_ten_thousandth_over_the_parent_are_rejected() {
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("10"), List.of(
                new SplitLine(Money.inr("5.0001"), "a", null),
                new SplitLine(Money.inr("5"), "b", null))))
                .isInstanceOf(DomainValidationException.class)
                .hasMessage("Splits sum to 10.0001 but the transaction amount is 10.00.");
    }

    @Test
    void sub_paisa_splits_that_sum_exactly_are_accepted() {
        // 0.0001 + 9.9999 = 10.0000
        assertThat(TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("10.00"), List.of(
                new SplitLine(Money.inr("0.0001"), "rounding", null),
                new SplitLine(Money.inr("9.9999"), "food", null))))
                .extracting(SplitLine::amount)
                .containsExactly(Money.inr("0.0001"), Money.inr("9.9999"));
    }

    @Test
    void a_single_split_equal_to_the_parent_is_accepted() {
        assertThat(TransactionLabels.splits(TransactionKind.INCOME, Money.inr("85000"),
                List.of(new SplitLine(Money.inr("85000.0000"), "Salary", null)))).hasSize(1);
    }

    @Test
    void duplicate_categories_are_kept_as_separate_lines_in_order() {
        List<SplitLine> splits = TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("300"), List.of(
                new SplitLine(Money.inr("100"), "Food", "lunch"),
                new SplitLine(Money.inr("150"), " Food ", "dinner"),
                new SplitLine(Money.inr("50"), "Food", null)));

        assertThat(splits).containsExactly(
                new SplitLine(Money.inr("100"), "Food", "lunch"),
                new SplitLine(Money.inr("150"), "Food", "dinner"),
                new SplitLine(Money.inr("50"), "Food", null));
    }

    @Test
    void exactly_fifty_splits_are_allowed() {
        List<SplitLine> fifty = Collections.nCopies(TransactionLabels.MAX_SPLITS,
                new SplitLine(Money.inr("0.01"), null, null));

        assertThat(TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("0.50"), fifty)).hasSize(50);
    }

    @Test
    void a_single_negative_split_is_rejected_even_when_the_total_matches() {
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("10.00"), List.of(
                new SplitLine(Money.inr("10.0001"), "a", null),
                new SplitLine(Money.inr("-0.0001"), "b", null))))
                .isInstanceOf(DomainValidationException.class)
                .hasMessage("Each split amount must be positive.");
    }

    @Test
    void opening_balances_cannot_be_split() {
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.OPENING_BALANCE, Money.inr("10"),
                List.of(new SplitLine(Money.inr("10"), "a", null))))
                .isInstanceOf(DomainValidationException.class)
                .hasMessage("Only expenses and income can be split.");
    }

    @Test
    void split_notes_and_categories_are_bounded() {
        assertThat(TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("1"),
                List.of(new SplitLine(Money.inr("1"), "c".repeat(64), "n".repeat(200))))).hasSize(1);
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("1"),
                List.of(new SplitLine(Money.inr("1"), null, "n".repeat(201)))))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("1"),
                List.of(new SplitLine(Money.inr("1"), "c".repeat(65), null))))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void tag_limit_counts_distinct_normalised_tags() {
        List<String> twenty = IntStream.rangeClosed(1, 20).mapToObj(i -> "tag" + i).toList();
        List<String> twentyOne = IntStream.rangeClosed(1, 21).mapToObj(i -> "tag" + i).toList();
        List<String> manyDuplicates = Collections.nCopies(30, " Trip ");

        assertThat(TransactionLabels.tags(twenty)).hasSize(20);
        assertThatThrownBy(() -> TransactionLabels.tags(twentyOne)).isInstanceOf(DomainValidationException.class);
        assertThat(TransactionLabels.tags(manyDuplicates)).containsExactly("trip");
        assertThat(TransactionLabels.tags(List.of("t".repeat(50)))).hasSize(1);
    }

    @Test
    void description_is_bounded_at_five_hundred_characters_after_trimming() {
        assertThat(TransactionLabels.description("  " + "d".repeat(500) + "  ")).hasSize(500);
        assertThatThrownBy(() -> TransactionLabels.description("d".repeat(501)))
                .isInstanceOf(DomainValidationException.class);
        assertThat(TransactionLabels.description("   ")).isNull();
    }
}
