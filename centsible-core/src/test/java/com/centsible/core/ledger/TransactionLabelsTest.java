package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Currency;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionLabelsTest {

    @Test
    void splits_that_sum_exactly_to_the_parent_are_accepted() {
        // 1500.00 = 1000.00 (groceries) + 333.33 + 166.67 (household)
        List<SplitLine> splits = TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("1500.00"), List.of(
                new SplitLine(Money.inr("1000.00"), " Groceries ", null),
                new SplitLine(Money.inr("333.33"), "Household", "  soap "),
                new SplitLine(Money.inr("166.67"), "Household", "")));

        assertThat(splits).containsExactly(
                new SplitLine(Money.inr("1000"), "Groceries", null),
                new SplitLine(Money.inr("333.33"), "Household", "soap"),
                new SplitLine(Money.inr("166.67"), "Household", null));
    }

    @Test
    void scale_differences_between_splits_and_parent_do_not_matter() {
        // 9.5 + 0.50 = 10.00, which compares equal to a parent of 10.0
        assertThat(TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("10.0"), List.of(
                new SplitLine(Money.inr("9.5"), "a", null),
                new SplitLine(Money.inr("0.50"), "b", null)))).hasSize(2);
    }

    @Test
    void splits_off_by_one_ten_thousandth_are_rejected() {
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("100.00"), List.of(
                new SplitLine(Money.inr("33.3333"), "a", null),
                new SplitLine(Money.inr("33.3333"), "b", null),
                new SplitLine(Money.inr("33.3333"), "c", null))))
                .isInstanceOf(DomainValidationException.class)
                .hasMessage("Splits sum to 99.9999 but the transaction amount is 100.00.");
    }

    @Test
    void allocated_splits_always_sum_exactly() {
        // Money.allocate gives 33.34 + 33.33 + 33.33 = 100.00
        List<SplitLine> splits = Money.inr("100.00").allocate(3).stream()
                .map(share -> new SplitLine(share, "shared", null)).toList();
        assertThat(TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("100.00"), splits)).hasSize(3);
    }

    @Test
    void splits_must_be_positive() {
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("10.00"), List.of(
                new SplitLine(Money.inr("15.00"), "a", null),
                new SplitLine(Money.inr("-5.00"), "b", null))))
                .isInstanceOf(DomainValidationException.class)
                .hasMessage("Each split amount must be positive.");
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("10.00"), List.of(
                new SplitLine(Money.inr("10.00"), "a", null),
                new SplitLine(Money.zeroInr(), "b", null))))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void splits_must_be_in_the_parent_currency() {
        Money usd = Money.of("10.00", Currency.getInstance("USD"));
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("10.00"),
                List.of(new SplitLine(usd, "a", null))))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void transfers_cannot_be_split() {
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.TRANSFER, Money.inr("10.00"),
                List.of(new SplitLine(Money.inr("10.00"), "a", null))))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void no_splits_means_not_split() {
        assertThat(TransactionLabels.splits(TransactionKind.TRANSFER, Money.inr("1"), null)).isEmpty();
        assertThat(TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("1"), List.of())).isEmpty();
    }

    @Test
    void too_many_splits_are_rejected() {
        List<SplitLine> splits = new ArrayList<>(Collections.nCopies(51, new SplitLine(Money.inr("1"), null, null)));
        assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr("51"), splits))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void tags_are_trimmed_lower_cased_deduplicated_and_sorted() {
        assertThat(TransactionLabels.tags(List.of(" Trip ", "goa", "TRIP", "Food")))
                .containsExactly("food", "goa", "trip");
        assertThat(TransactionLabels.tags(null)).isEmpty();
    }

    @Test
    void blank_or_long_tags_are_rejected() {
        assertThatThrownBy(() -> TransactionLabels.tags(List.of(" "))).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> TransactionLabels.tags(List.of("x".repeat(51))))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void blank_category_means_uncategorised() {
        assertThat(TransactionLabels.category("   ")).isNull();
        assertThat(TransactionLabels.category(" Food ")).isEqualTo("Food");
        assertThatThrownBy(() -> TransactionLabels.category("x".repeat(65)))
                .isInstanceOf(DomainValidationException.class);
    }
}
