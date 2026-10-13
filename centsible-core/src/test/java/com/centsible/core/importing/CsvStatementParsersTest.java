package com.centsible.core.importing;

import com.centsible.core.importing.ParseResult.ParsedRow;
import com.centsible.core.importing.ParseResult.RowError;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static com.centsible.core.importing.TransactionDirection.CREDIT;
import static com.centsible.core.importing.TransactionDirection.DEBIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Both fictional bank formats against their synthetic sample files, with exact rows and amounts. */
class CsvStatementParsersTest {

    private static final UUID ACCOUNT = UUID.fromString("00000000-0000-0000-0000-00000000a001");

    private final AsterBankCsvParser aster = new AsterBankCsvParser();
    private final KestrelBankCsvParser kestrel = new KestrelBankCsvParser();
    private final StatementParsers registry = new StatementParsers(List.of(aster, kestrel));

    @Test
    void aster_sample_parses_to_exact_rows() {
        ParseResult result = aster.parse(StatementSamples.file(StatementSamples.ASTER_SAMPLE), ACCOUNT);

        assertThat(result.formatId()).isEqualTo("aster-csv");
        assertThat(result.errors()).isEmpty();
        assertThat(result.rows()).extracting(ParsedRow::lineNumber).containsExactly(7, 8, 9, 10, 11, 12, 13);
        assertThat(result.rows()).extracting(ParsedRow::transaction).containsExactly(
                row("2026-03-01", "85000.00", CREDIT, "NEFT CR-ACME DEMO SOFTWARE PVT LTD-SALARY MAR 2026",
                        "NEFTDEMO00000001"),
                row("2026-03-03", "486.00", DEBIT, "UPI/600000000001/SWIGGY/swiggy.demo@okdemo", "UPI600000000001"),
                row("2026-03-05", "22000.00", DEBIT, "UPI/600000000002/RENT MARCH/landlord.demo@okdemo",
                        "UPI600000000002"),
                row("2026-03-10", "12450.00", DEBIT, "ACH DR-NORTHWIND DEMO FINANCE-LOAN EMI", "ACHDEMO0000010"),
                row("2026-03-12", "2315.50", DEBIT, "POS DEMO BIGBASKET BENGALURU", null),
                row("2026-03-15", "5000.00", DEBIT, "ATM WDL DEMO ATM 0001", "ATMDEMO0000015"),
                row("2026-03-20", "120.00", CREDIT, "UPI/600000000003/REFUND SWIGGY/swiggy.demo@okdemo",
                        "UPI600000000003"));
    }

    @Test
    void kestrel_sample_parses_to_exact_rows_and_skips_the_footer() {
        ParseResult result = kestrel.parse(StatementSamples.file(StatementSamples.KESTREL_SAMPLE), ACCOUNT);

        assertThat(result.formatId()).isEqualTo("kestrel-csv");
        assertThat(result.errors()).isEmpty();
        assertThat(result.rows()).extracting(ParsedRow::lineNumber).containsExactly(2, 3, 4, 5, 6, 7);
        assertThat(result.rows()).extracting(ParsedRow::transaction).containsExactly(
                row("2026-03-02", "349.00", DEBIT, "UPI-ZOMATO-zomato.demo@okdemo-700000000001", "700000000001"),
                row("2026-03-04", "649.00", DEBIT, "NETFLIX DEMO SUBSCRIPTION", "KSB0000000004"),
                row("2026-03-07", "1500.00", CREDIT, "IMPS-P2P-RAVI DEMO-REIMBURSEMENT", "IMPSDEMO0007"),
                row("2026-03-11", "212.40", DEBIT, "UPI-UBER DEMO-uber.demo@okdemo-700000000002", "700000000002"),
                row("2026-03-18", "3000.00", DEBIT, "FUEL STATION DEMO, HSR LAYOUT", null),
                row("2026-03-25", "102345.67", CREDIT, "INTEREST CREDIT", "KSB0000000025"));
        Money credits = Money.sum(result.rows().stream().map(ParsedRow::transaction)
                .filter(t -> t.direction() == CREDIT).map(NormalizedTransaction::amount).toList(), Money.INR);
        assertThat(credits).isEqualTo(Money.inr("103845.67"));
    }

    @Test
    void malformed_rows_become_row_errors_and_good_rows_survive() {
        ParseResult result = aster.parse(StatementSamples.file(StatementSamples.ASTER_MALFORMED), ACCOUNT);

        assertThat(result.rows()).extracting(ParsedRow::lineNumber).containsExactly(3, 11, 12);
        assertThat(result.rows().get(0).transaction().amount()).isEqualTo(Money.inr("100.00"));
        assertThat(result.rows().get(2).transaction().amount()).isEqualTo(Money.inr("100000.00"));
        assertThat(result.rows().get(2).transaction().direction()).isEqualTo(CREDIT);
        assertThat(result.errors()).containsExactly(
                new RowError(4, "Txn Date is not a valid date."),
                new RowError(5, "Both Debit and Credit are filled."),
                new RowError(6, "Neither Debit nor Credit is filled."),
                new RowError(7, "Expected 7 columns but found 3."),
                new RowError(8, "Debit is not a valid positive amount."),
                new RowError(9, "Debit is not a valid positive amount."),
                new RowError(10, "Description is missing."));
    }

    @Test
    void row_errors_never_echo_cell_contents() {
        String statement = "Date,Narration,Chq/Ref Number,Amount (INR),Dr/Cr,Closing Balance\n"
                + "01-Mar-2026,CARD 4111111111111111,REF1,abc4111111111111111,DR,0\n";
        ParseResult result = kestrel.parse(StatementFile.ofText("s.csv", statement), ACCOUNT);

        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).message()).doesNotContain("4111");
    }

    @Test
    void an_unclosed_quote_stops_reading_but_keeps_earlier_rows() {
        String statement = "Date,Narration,Chq/Ref Number,Amount (INR),Dr/Cr,Closing Balance\n"
                + "01-Mar-2026,OK,REF1,10.00,DR,0\n"
                + "02-Mar-2026,\"BROKEN,REF2,10.00,DR,0\n"
                + "03-Mar-2026,LOST,REF3,10.00,DR,0\n";
        ParseResult result = kestrel.parse(StatementFile.ofText("s.csv", statement), ACCOUNT);

        assertThat(result.rows()).hasSize(1);
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).message()).startsWith("Malformed CSV");
    }

    @Test
    void registry_detects_each_format_from_its_header() {
        assertThat(registry.select(StatementSamples.file(StatementSamples.ASTER_SAMPLE), null)).isSameAs(aster);
        assertThat(registry.select(StatementSamples.file(StatementSamples.KESTREL_SAMPLE), null)).isSameAs(kestrel);
        assertThat(registry.select(StatementSamples.file(StatementSamples.KESTREL_SAMPLE), "kestrel-csv"))
                .isSameAs(kestrel);
    }

    @Test
    void registry_rejects_unknown_and_mismatched_formats() {
        StatementFile unknown = StatementFile.ofText("x.csv", "a,b,c\n1,2,3\n");
        assertThatThrownBy(() -> registry.select(unknown, null))
                .isInstanceOf(ImportRejectedException.class)
                .hasMessage("Unrecognised statement format. Supported: aster-csv, kestrel-csv.");
        assertThatThrownBy(() -> registry.select(StatementSamples.file(StatementSamples.ASTER_SAMPLE), "kestrel-csv"))
                .isInstanceOf(ImportRejectedException.class);
        assertThatThrownBy(() -> registry.select(unknown, "nope")).isInstanceOf(ImportRejectedException.class);
    }

    @Test
    void file_caps_and_encoding_are_enforced() {
        assertThatThrownBy(() -> StatementFile.of("x.csv", new byte[0])).isInstanceOf(ImportRejectedException.class);
        assertThatThrownBy(() -> StatementFile.of("x.csv", new byte[ImportLimits.MAX_FILE_BYTES + 1]))
                .isInstanceOf(ImportRejectedException.class).hasMessageContaining("larger than");
        assertThatThrownBy(() -> StatementFile.of("x.csv", new byte[] {(byte) 0xC3, (byte) 0x28}))
                .isInstanceOf(ImportRejectedException.class).hasMessage("The statement file is not UTF-8 text.");
        assertThatThrownBy(() -> StatementFile.of("x.csv", "a\0b".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ImportRejectedException.class);
        assertThat(StatementFile.of("x.csv", "﻿Date".getBytes(StandardCharsets.UTF_8)).text()).isEqualTo("Date");
    }

    @Test
    void row_cap_rejects_the_whole_file() {
        StringBuilder statement = new StringBuilder("Date,Narration,Chq/Ref Number,Amount (INR),Dr/Cr,Closing Balance\n");
        for (int i = 0; i <= ImportLimits.MAX_ROWS; i++) {
            statement.append("01-Mar-2026,R,,1.00,DR,0\n");
        }
        StatementFile file = StatementFile.ofText("big.csv", statement.toString());
        assertThatThrownBy(() -> kestrel.parse(file, ACCOUNT))
                .isInstanceOf(ImportRejectedException.class).hasMessageContaining("more than 5000 rows");
    }

    @Test
    void seed_copies_of_the_samples_match_the_test_resources() throws Exception {
        for (String name : List.of(StatementSamples.ASTER_SAMPLE, StatementSamples.KESTREL_SAMPLE)) {
            Path seedCopy = Path.of("..", "seed", "statements", name);
            if (Files.exists(seedCopy)) {
                assertThat(Files.readAllBytes(seedCopy)).as(name).isEqualTo(StatementSamples.bytes(name));
            }
        }
    }

    private static NormalizedTransaction row(String date, String amount, TransactionDirection direction,
                                             String description, String reference) {
        return new NormalizedTransaction(LocalDate.parse(date), Money.inr(amount), direction, description, ACCOUNT,
                TransactionSource.CSV, reference);
    }
}
