package com.centsible.core.recurring;

import com.centsible.core.money.Money;
import com.centsible.core.recurring.RecurringDetector.Expense;
import com.centsible.core.recurring.RecurringDetector.RecurringExpense;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RecurringDetectorTest {

    private int seq;

    private Expense expense(String date, String amount, String description) {
        seq++;
        return new Expense(new UUID(0, seq), LocalDate.parse(date), Money.inr(amount), description, "Subscriptions");
    }

    @Test
    void detects_a_subscription_with_jitter_in_dates_and_amounts() {
        // Gaps: 3 Jun -> 2 Jul = 29, 2 Jul -> 6 Aug = 35, 6 Aug -> 31 Aug = 25, 31 Aug -> 1 Oct = 31 (all within 25..35).
        // Amounts 649, 649, 655.50, 649, 640: median 649, tolerance max(1, 64.90) -> all kept.
        List<Expense> history = List.of(
                expense("2026-06-03", "649", "UPI/111/NETFLIX/netflix@okdemo"),
                expense("2026-07-02", "649.00", "UPI/222/NETFLIX/netflix@okdemo"),
                expense("2026-08-06", "655.50", "NETFLIX SUBSCRIPTION"),
                expense("2026-08-31", "649", "UPI/333/NETFLIX/netflix@okdemo"),
                expense("2026-10-01", "640", "UPI/444/NETFLIX/netflix@okdemo"),
                expense("2026-10-02", "450", "UPI/555/SWIGGY/swiggy@okdemo"));

        List<RecurringExpense> found = RecurringDetector.detect(history, LocalDate.of(2026, 10, 13));

        assertThat(found).hasSize(1);
        RecurringExpense netflix = found.get(0);
        assertThat(netflix.key()).isEqualTo("NETFLIX");
        assertThat(netflix.occurrences()).isEqualTo(5);
        assertThat(netflix.typicalAmount()).isEqualTo(Money.inr("649"));
        assertThat(netflix.lastAmount()).isEqualTo(Money.inr("640"));
        assertThat(netflix.nextExpectedDate()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(netflix.nextExpectedAmount()).isEqualTo(Money.inr("649"));
    }

    @Test
    void rent_through_february_and_even_count_median() {
        // 31 Jan -> 28 Feb = 28 days; 28 Feb -> 31 Mar = 31 days; 31 Mar -> 30 Apr = 30.
        // Amounts 25,000 / 25,000 / 25,500 / 25,500: median = (25,000 + 25,500) / 2 = 25,250.
        List<Expense> history = List.of(
                expense("2026-01-31", "25000", "Rent to landlord"),
                expense("2026-02-28", "25000", "Rent to landlord"),
                expense("2026-03-31", "25500", "Rent to landlord"),
                expense("2026-04-30", "25500", "Rent to landlord"));
        List<RecurringExpense> found = RecurringDetector.detect(history, LocalDate.of(2026, 5, 10));
        assertThat(found).singleElement().satisfies(rent -> {
            assertThat(rent.key()).isEqualTo("RENT");
            assertThat(rent.typicalAmount()).isEqualTo(Money.inr("25250"));
            // 30 Apr + 1 month = 30 May
            assertThat(rent.nextExpectedDate()).isEqualTo(LocalDate.of(2026, 5, 30));
        });
    }

    @Test
    void one_off_purchase_from_the_same_merchant_is_ignored() {
        List<Expense> history = List.of(
                expense("2026-07-05", "10379.18", "NACH HDFCLOAN EMI 1234"),
                expense("2026-08-05", "10379.18", "NACH HDFCLOAN EMI 1235"),
                expense("2026-08-20", "250000", "NACH HDFCLOAN prepayment"),
                expense("2026-09-04", "10379.18", "NACH HDFCLOAN EMI 1236"),
                expense("2026-10-06", "10379.18", "NACH HDFCLOAN EMI 1237"));
        List<RecurringExpense> found = RecurringDetector.detect(history, LocalDate.of(2026, 10, 13));
        assertThat(found).singleElement().satisfies(emi -> {
            assertThat(emi.occurrences()).isEqualTo(4);
            assertThat(emi.typicalAmount()).isEqualTo(Money.inr("10379.18"));
        });
    }

    @Test
    void amount_tolerance_is_ten_percent_of_the_median_inclusive() {
        Money median = Money.inr("500");
        assertThat(RecurringDetector.similar(median, Money.inr("550"))).isTrue();
        assertThat(RecurringDetector.similar(median, Money.inr("550.0001"))).isFalse();
        assertThat(RecurringDetector.similar(median, Money.inr("450"))).isTrue();
        // small amounts: the 1.00 floor
        assertThat(RecurringDetector.similar(Money.inr("5"), Money.inr("6"))).isTrue();
        assertThat(RecurringDetector.similar(Money.inr("5"), Money.inr("6.01"))).isFalse();
    }

    @Test
    void gaps_outside_25_to_35_days_are_not_monthly() {
        List<Expense> weekly = List.of(
                expense("2026-09-01", "100", "Gym"),
                expense("2026-09-08", "100", "Gym"),
                expense("2026-09-15", "100", "Gym"),
                expense("2026-09-22", "100", "Gym"));
        assertThat(RecurringDetector.detect(weekly, LocalDate.of(2026, 10, 1))).isEmpty();

        List<Expense> boundary = List.of(
                expense("2026-06-01", "100", "Cloud storage"),
                expense("2026-06-26", "100", "Cloud storage"),   // 25 days
                expense("2026-07-31", "100", "Cloud storage"));  // 35 days
        assertThat(RecurringDetector.detect(boundary, LocalDate.of(2026, 8, 10))).hasSize(1);

        List<Expense> tooLong = List.of(
                expense("2026-06-01", "100", "Cloud storage"),
                expense("2026-06-26", "100", "Cloud storage"),
                expense("2026-08-01", "100", "Cloud storage"));  // 36 days
        assertThat(RecurringDetector.detect(tooLong, LocalDate.of(2026, 8, 10))).isEmpty();
    }

    @Test
    void needs_three_occurrences_and_a_recent_one() {
        List<Expense> two = List.of(expense("2026-08-01", "199", "Spotify"), expense("2026-09-01", "199", "Spotify"));
        assertThat(RecurringDetector.detect(two, LocalDate.of(2026, 9, 10))).isEmpty();

        List<Expense> stopped = List.of(expense("2026-05-01", "199", "Spotify"), expense("2026-06-01", "199", "Spotify"),
                expense("2026-07-01", "199", "Spotify"));
        // 1 Jul -> 15 Aug = 45 days: still active; 16 Aug = 46 days: stopped
        assertThat(RecurringDetector.detect(stopped, LocalDate.of(2026, 8, 15))).hasSize(1);
        assertThat(RecurringDetector.detect(stopped, LocalDate.of(2026, 8, 16))).isEmpty();
    }

    @Test
    void results_are_deterministic_regardless_of_input_order() {
        List<Expense> history = new ArrayList<>(List.of(
                expense("2026-07-10", "999", "Prime video"),
                expense("2026-08-10", "999", "Prime video"),
                expense("2026-09-10", "999", "Prime video"),
                expense("2026-07-01", "300", "Jio recharge"),
                expense("2026-08-01", "300", "Jio recharge"),
                expense("2026-09-01", "300", "Jio recharge")));
        List<RecurringExpense> first = RecurringDetector.detect(history, LocalDate.of(2026, 9, 20));
        java.util.Collections.reverse(history);
        List<RecurringExpense> second = RecurringDetector.detect(history, LocalDate.of(2026, 9, 20));
        assertThat(first).isEqualTo(second);
        assertThat(first).extracting(RecurringExpense::key).containsExactly("JIO", "PRIME");
    }

    @Test
    void key_falls_back_to_the_normalized_description() {
        assertThat(RecurringDetector.key("UPI/600000000001/SWIGGY/swiggy.demo@okdemo")).isEqualTo("SWIGGY");
        assertThat(RecurringDetector.key("12345")).isNull();
        assertThat(RecurringDetector.key(null)).isNull();
    }
}
