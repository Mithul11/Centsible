package com.centsible.core.seed;

import com.centsible.core.idempotency.RequestFingerprint;
import com.centsible.core.importing.AsterBankCsvParser;
import com.centsible.core.importing.ParseResult;
import com.centsible.core.importing.StatementFile;
import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.money.Money;
import com.centsible.core.seed.DemoDataGenerator.DemoDataset;
import com.centsible.core.seed.DemoDataGenerator.DemoTransaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

class DemoDataGeneratorTest {

    private final DemoDataset dataset = DemoDataGenerator.generate();

    @Test
    void same_seed_gives_identical_data_and_a_pinned_fingerprint() {
        assertThat(DemoDataGenerator.generate()).isEqualTo(dataset);
        assertThat(DemoDataGenerator.generate(1L, DemoDataGenerator.DEFAULT_END_MONTH)).isNotEqualTo(dataset);
        // Pinned so a change to the generator (or a JDK whose Random differs) is noticed, not silently reseeded.
        assertThat(RequestFingerprint.of(DemoStatementWriter.toCsv(dataset))).isEqualTo(PINNED_FINGERPRINT);
    }

    @Test
    void covers_six_months_with_salary_rent_one_emi_and_subscriptions() {
        assertThat(dataset.openingDate()).isEqualTo(LocalDate.of(2026, 3, 31));
        assertThat(dataset.transactions()).allSatisfy(row -> {
            assertThat(YearMonth.from(row.date())).isBetween(YearMonth.of(2026, 4), YearMonth.of(2026, 9));
            assertThat(row.amount().isPositive()).isTrue();
            assertThat(row.amount().toBigDecimal().stripTrailingZeros().scale()).isLessThanOrEqualTo(2);
            assertThat(row.description()).doesNotContainPattern("\\d{12,}");
        });
        assertThat(count(row -> row.description().contains("-SALARY "))).isEqualTo(6);
        assertThat(count(row -> row.category().equals("Rent"))).isEqualTo(6);
        assertThat(count(row -> row.category().equals("Loan EMI"))).isEqualTo(6);
        assertThat(dataset.transactions().stream().filter(row -> row.category().equals("Loan EMI"))
                .map(DemoTransaction::description).distinct()).hasSize(1);
        assertThat(count(row -> row.category().equals("Subscriptions"))).isEqualTo(18);
        assertThat(dataset.transactions()).extracting(DemoTransaction::description)
                .contains("POS APOLLO DEMO PHARMACY", "POS CROMA DEMO ELECTRONICS LAPTOP",
                        "MAKEMYTRIP DEMO FLIGHT BLR-DEL");
        assertThat(dataset.transactions()).extracting(DemoTransaction::reference).doesNotHaveDuplicates();
    }

    @Test
    void balance_never_goes_negative() {
        BigDecimal balance = dataset.openingBalance().toBigDecimal();
        for (DemoTransaction row : dataset.transactions()) {
            balance = row.direction() == TransactionDirection.DEBIT
                    ? balance.subtract(row.amount().toBigDecimal()) : balance.add(row.amount().toBigDecimal());
            assertThat(balance.signum()).as("balance after %s", row.reference()).isNotNegative();
        }
    }

    @Test
    void the_csv_export_round_trips_through_the_aster_parser() {
        UUID account = UUID.randomUUID();
        ParseResult parsed = new AsterBankCsvParser().parse(
                StatementFile.ofText("demo.csv", DemoStatementWriter.toCsv(dataset)), account);

        assertThat(parsed.errors()).isEmpty();
        assertThat(parsed.rows()).hasSameSizeAs(dataset.transactions());
        for (int i = 0; i < parsed.rows().size(); i++) {
            DemoTransaction expected = dataset.transactions().get(i);
            var actual = parsed.rows().get(i).transaction();
            assertThat(actual.amount()).isEqualTo(expected.amount());
            assertThat(actual.direction()).isEqualTo(expected.direction());
            assertThat(actual.description()).isEqualTo(expected.description());
            assertThat(actual.reference()).isEqualTo(expected.reference());
            assertThat(actual.date()).isEqualTo(expected.date());
        }
    }

    @Test
    void exported_cells_neutralise_spreadsheet_formulas() {
        assertThat(DemoStatementWriter.cell("=HYPERLINK(\"x\")")).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(DemoStatementWriter.cell("+91 call")).isEqualTo("'+91 call");
        assertThat(DemoStatementWriter.cell("-5")).isEqualTo("'-5");
        assertThat(DemoStatementWriter.cell("@SUM(A1)")).isEqualTo("'@SUM(A1)");
        assertThat(DemoStatementWriter.cell("FUEL, HSR")).isEqualTo("\"FUEL, HSR\"");
        assertThat(DemoStatementWriter.cell("SWIGGY")).isEqualTo("SWIGGY");
    }

    @Test
    void the_committed_seed_statement_matches_the_generator() throws Exception {
        Path committed = Path.of("..", "seed", "demo", "aster-demo-6-months.csv");
        if (Files.exists(committed)) {
            assertThat(Files.readString(committed, StandardCharsets.UTF_8)).isEqualTo(DemoStatementWriter.toCsv(dataset));
        }
    }

    @Test
    void totals_are_exact() {
        Money credits = Money.sum(dataset.transactions().stream().filter(r -> r.direction() == TransactionDirection.CREDIT)
                .map(DemoTransaction::amount).toList(), Money.INR);
        assertThat(credits).isEqualTo(Money.inr("525000.00"));
    }

    private long count(Predicate<DemoTransaction> predicate) {
        return dataset.transactions().stream().filter(predicate).count();
    }

    private static final String PINNED_FINGERPRINT =
            "1285bce87141aa396a555497a8967bff2e2fb0eff640c6203b3a90d84fbfd306";

    @SuppressWarnings("unused")
    private static List<DemoTransaction> rows(DemoDataset dataset) {
        return dataset.transactions();
    }
}
