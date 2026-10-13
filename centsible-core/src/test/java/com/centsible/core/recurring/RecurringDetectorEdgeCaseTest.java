package com.centsible.core.recurring;

import com.centsible.core.money.Money;
import com.centsible.core.recurring.RecurringDetector.Expense;
import com.centsible.core.recurring.RecurringDetector.RecurringExpense;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RecurringDetectorEdgeCaseTest {

    private int seq;

    private Expense expense(String date, String amount, String description) {
        return expense(date, Money.inr(amount), description);
    }

    private Expense expense(String date, Money amount, String description) {
        seq++;
        return new Expense(new UUID(0, seq), LocalDate.parse(date), amount, description, "Bills");
    }

    @Test
    void a_24_day_gap_is_too_short() {
        List<Expense> history = List.of(
                expense("2026-06-01", "299", "Broadband"),
                expense("2026-06-25", "299", "Broadband"),   // 24 days
                expense("2026-07-25", "299", "Broadband"));  // 30 days
        assertThat(RecurringDetector.detect(history, LocalDate.of(2026, 8, 1))).isEmpty();
    }

    @Test
    void gaps_of_exactly_25_days_throughout_are_monthly() {
        List<Expense> history = List.of(
                expense("2026-01-01", "299", "Broadband"),
                expense("2026-01-26", "299", "Broadband"),
                expense("2026-02-20", "299", "Broadband"));
        assertThat(RecurringDetector.detect(history, LocalDate.of(2026, 3, 1))).singleElement()
                .satisfies(found -> assertThat(found.nextExpectedDate()).isEqualTo(LocalDate.of(2026, 3, 20)));
    }

    @Test
    void an_outlier_that_leaves_fewer_than_three_is_not_recurring() {
        // median of 100, 100, 1,000 is 100; tolerance max(1, 10) = 10; 1,000 dropped -> 2 left
        List<Expense> history = List.of(
                expense("2026-06-01", "100", "Water bill"),
                expense("2026-07-01", "100", "Water bill"),
                expense("2026-08-01", "1000", "Water bill"));
        assertThat(RecurringDetector.detect(history, LocalDate.of(2026, 8, 10))).isEmpty();
    }

    @Test
    void even_count_median_ignores_a_large_outlier() {
        // amounts 100, 100, 100, 5,000: median = (100 + 100) / 2 = 100; 5,000 dropped; 3 monthly ones left
        List<Expense> history = List.of(
                expense("2026-06-01", "100", "Water bill"),
                expense("2026-06-15", "5000", "Water bill"),
                expense("2026-07-01", "100", "Water bill"),
                expense("2026-08-01", "100", "Water bill"));
        assertThat(RecurringDetector.detect(history, LocalDate.of(2026, 8, 10))).singleElement().satisfies(found -> {
            assertThat(found.occurrences()).isEqualTo(3);
            assertThat(found.typicalAmount()).isEqualTo(Money.inr("100"));
            assertThat(found.transactionIds()).doesNotContain(new UUID(0, 2));
        });
    }

    @Test
    void amount_jitter_inside_and_just_outside_ten_percent() {
        // median of 500, 500, 550 is 500; 550 is exactly +10%: kept, typical stays 500
        List<Expense> inside = List.of(
                expense("2026-06-01", "500", "Gas cylinder"),
                expense("2026-07-01", "500", "Gas cylinder"),
                expense("2026-08-01", "550", "Gas cylinder"));
        assertThat(RecurringDetector.detect(inside, LocalDate.of(2026, 8, 10))).singleElement().satisfies(found -> {
            assertThat(found.occurrences()).isEqualTo(3);
            assertThat(found.lastAmount()).isEqualTo(Money.inr("550"));
            assertThat(found.typicalAmount()).isEqualTo(Money.inr("500"));
        });

        // 550.0001 is above +10% of 500: dropped, leaving 2
        List<Expense> outside = List.of(
                expense("2026-06-01", "500", "Gas cylinder"),
                expense("2026-07-01", "500", "Gas cylinder"),
                expense("2026-08-01", "550.0001", "Gas cylinder"));
        assertThat(RecurringDetector.detect(outside, LocalDate.of(2026, 8, 10))).isEmpty();
    }

    @Test
    void a_similar_extra_payment_mid_month_breaks_the_cadence_as_implemented() {
        // 1 Jul -> 15 Jul is 14 days; similar amounts are all kept, so the group is not monthly
        List<Expense> history = List.of(
                expense("2026-06-01", "199", "Music"),
                expense("2026-07-01", "199", "Music"),
                expense("2026-07-15", "199", "Music"),
                expense("2026-08-01", "199", "Music"));
        assertThat(RecurringDetector.detect(history, LocalDate.of(2026, 8, 10))).isEmpty();
    }

    @Test
    void expenses_after_today_are_ignored() {
        List<Expense> history = List.of(
                expense("2026-06-01", "199", "Music"),
                expense("2026-07-01", "199", "Music"),
                expense("2026-08-01", "199", "Music"),
                expense("2026-09-01", "199", "Music"));
        assertThat(RecurringDetector.detect(history, LocalDate.of(2026, 8, 10))).singleElement().satisfies(found -> {
            assertThat(found.occurrences()).isEqualTo(3);
            assertThat(found.lastDate()).isEqualTo(LocalDate.of(2026, 8, 1));
        });
    }

    @Test
    void currencies_are_grouped_separately() {
        Currency usd = Currency.getInstance("USD");
        List<Expense> history = List.of(
                expense("2026-06-03", "999", "Cloud"),
                expense("2026-07-03", "999", "Cloud"),
                expense("2026-08-03", "999", "Cloud"),
                expense("2026-06-05", Money.of("12", usd), "Cloud"),
                expense("2026-07-05", Money.of("12", usd), "Cloud"));
        assertThat(RecurringDetector.detect(history, LocalDate.of(2026, 8, 10))).singleElement().satisfies(found -> {
            assertThat(found.occurrences()).isEqualTo(3);
            assertThat(found.typicalAmount()).isEqualTo(Money.inr("999"));
        });
    }

    @Test
    void next_expected_date_after_31_january_is_28_february() {
        // 30 Nov -> 31 Dec = 31 days; 31 Dec -> 31 Jan = 31 days; 31 Jan + 1 month = 28 Feb 2026
        List<Expense> history = List.of(
                expense("2025-11-30", "1500", "Society maintenance"),
                expense("2025-12-31", "1500", "Society maintenance"),
                expense("2026-01-31", "1500", "Society maintenance"));
        assertThat(RecurringDetector.detect(history, LocalDate.of(2026, 2, 5))).singleElement()
                .satisfies(found -> assertThat(found.nextExpectedDate()).isEqualTo(LocalDate.of(2026, 2, 28)));
    }

    @Test
    void median_of_an_even_count_rounds_half_even_to_four_places() {
        // (0.0001 + 0.0002) / 2 = 0.00015 -> 0.0002; (0.0002 + 0.0003) / 2 = 0.00025 -> 0.0002
        assertThat(RecurringDetector.median(List.of(Money.inr("0.0002"), Money.inr("0.0001"))))
                .isEqualTo(Money.inr("0.0002"));
        assertThat(RecurringDetector.median(List.of(Money.inr("0.0003"), Money.inr("0.0002"))))
                .isEqualTo(Money.inr("0.0002"));
    }
}
