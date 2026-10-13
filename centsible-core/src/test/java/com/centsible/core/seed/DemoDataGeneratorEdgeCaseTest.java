package com.centsible.core.seed;

import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.money.Money;
import com.centsible.core.seed.DemoDataGenerator.DemoDataset;
import com.centsible.core.seed.DemoDataGenerator.DemoTransaction;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Determinism for non-default seeds, a leap-year window, seed-independent totals, and CSV cell escaping. */
class DemoDataGeneratorEdgeCaseTest {

    private static final YearMonth LEAP_END = YearMonth.of(2028, 3);

    @Test
    void any_seed_and_end_month_reproduce_identical_rows_and_csv() {
        DemoDataset first = DemoDataGenerator.generate(42L, LEAP_END);
        DemoDataset second = DemoDataGenerator.generate(42L, LEAP_END);

        assertThat(second).isEqualTo(first);
        assertThat(DemoStatementWriter.toCsv(second)).isEqualTo(DemoStatementWriter.toCsv(first));
        assertThat(DemoDataGenerator.generate(43L, LEAP_END)).isNotEqualTo(first);
    }

    @Test
    void a_window_spanning_a_leap_february_has_valid_dates_and_one_salary_per_month() {
        DemoDataset dataset = DemoDataGenerator.generate(42L, LEAP_END);

        assertThat(dataset.openingDate()).isEqualTo(LocalDate.of(2027, 9, 30));
        assertThat(dataset.transactions()).allSatisfy(row ->
                assertThat(YearMonth.from(row.date())).isBetween(YearMonth.of(2027, 10), LEAP_END));
        assertThat(dataset.transactions()).extracting(DemoTransaction::date).contains(LocalDate.of(2028, 2, 29));
        Set<LocalDate> salaryDates = dataset.transactions().stream()
                .filter(row -> row.description().contains("-SALARY "))
                .map(DemoTransaction::date).collect(Collectors.toSet());
        assertThat(salaryDates).containsExactlyInAnyOrder(LocalDate.of(2027, 10, 1), LocalDate.of(2027, 11, 1),
                LocalDate.of(2027, 12, 1), LocalDate.of(2028, 1, 1), LocalDate.of(2028, 2, 1), LocalDate.of(2028, 3, 1));
    }

    @Test
    void rows_are_sorted_by_date_then_reference_and_references_are_well_formed() {
        List<DemoTransaction> rows = DemoDataGenerator.generate().transactions();

        assertThat(rows).isSortedAccordingTo(Comparator.comparing(DemoTransaction::date)
                .thenComparing(DemoTransaction::reference));
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.reference()).matches("SEED\\d{12}");
            assertThat(row.reference()).startsWith("SEED" + row.date().toString().replace("-", ""));
        });
    }

    @Test
    void fixed_and_one_off_amounts_are_exact_whatever_the_seed() {
        for (long seed : new long[] {DemoDataGenerator.DEFAULT_SEED, 1L, 42L}) {
            DemoDataset dataset = DemoDataGenerator.generate(seed, DemoDataGenerator.DEFAULT_END_MONTH);
            // Per month: rent 22000 + EMI 12450 + 649 + 119 + 299 = 35517.00; six months = 213102.00.
            assertThat(debitTotal(dataset, Set.of("Rent", "Loan EMI", "Subscriptions")).toBigDecimal())
                    .as("seed %d", seed).isEqualByComparingTo("213102.00");
            assertThat(debitTotal(dataset, Set.of("Health", "Shopping", "Travel")).toBigDecimal())
                    .as("seed %d", seed).isEqualByComparingTo("81249.00");
        }
    }

    @Test
    void csv_cells_neutralise_tab_and_carriage_return_and_escape_quotes() {
        assertThat(DemoStatementWriter.cell("\tSUM(A1)")).isEqualTo("'\tSUM(A1)");
        assertThat(DemoStatementWriter.cell("\rX")).isEqualTo("\"'\rX\"");
        assertThat(DemoStatementWriter.cell("DEMO \"QUOTED\"")).isEqualTo("\"DEMO \"\"QUOTED\"\"\"");
        assertThat(DemoStatementWriter.cell("LINE\nBREAK")).isEqualTo("\"LINE\nBREAK\"");
        assertThat(DemoStatementWriter.cell(null)).isEmpty();
        assertThat(DemoStatementWriter.cell("")).isEmpty();
    }

    @Test
    void the_csv_closing_balance_equals_opening_plus_credits_minus_debits() {
        DemoDataset dataset = DemoDataGenerator.generate();
        Money net = dataset.openingBalance();
        for (DemoTransaction row : dataset.transactions()) {
            net = row.direction() == TransactionDirection.CREDIT ? net.plus(row.amount()) : net.minus(row.amount());
        }
        String[] lines = DemoStatementWriter.toCsv(dataset).split("\n");
        String lastBalance = lines[lines.length - 1].substring(lines[lines.length - 1].lastIndexOf(',') + 1);

        assertThat(new java.math.BigDecimal(lastBalance.replace("\"", ""))).isEqualByComparingTo(net.toBigDecimal());
    }

    private static Money debitTotal(DemoDataset dataset, Set<String> categories) {
        return Money.sum(dataset.transactions().stream()
                .filter(row -> row.direction() == TransactionDirection.DEBIT)
                .filter(row -> categories.contains(row.category()))
                .map(DemoTransaction::amount).toList(), Money.INR);
    }
}
