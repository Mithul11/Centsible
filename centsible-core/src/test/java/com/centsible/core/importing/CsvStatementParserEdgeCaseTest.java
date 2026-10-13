package com.centsible.core.importing;

import com.centsible.core.importing.ParseResult.ParsedRow;
import com.centsible.core.importing.ParseResult.RowError;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static com.centsible.core.importing.TransactionDirection.CREDIT;
import static com.centsible.core.importing.TransactionDirection.DEBIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * File-shape and cell-level edge cases for both synthetic bank formats: line endings, BOM, quoting, blank lines,
 * header variations, column counts, date and amount boundaries, and the size caps. All data is invented.
 */
class CsvStatementParserEdgeCaseTest {

    private static final UUID ACCOUNT = UUID.fromString("00000000-0000-0000-0000-00000000a002");
    private static final String ASTER_HEADER = "Txn Date,Value Date,Description,Ref No./Cheque No.,Debit,Credit,Balance";
    private static final String KESTREL_HEADER = "Date,Narration,Chq/Ref Number,Amount (INR),Dr/Cr,Closing Balance";

    private final AsterBankCsvParser aster = new AsterBankCsvParser();
    private final KestrelBankCsvParser kestrel = new KestrelBankCsvParser();
    private final StatementParsers registry = new StatementParsers(List.of(aster, kestrel));

    // ---------------------------------------------------------------- line endings, BOM, blank lines

    @Test
    void crlf_and_lf_files_parse_to_identical_rows() {
        List<String> lines = List.of(ASTER_HEADER,
                "01/03/2026,01/03/2026,DEMO CHAI POINT,REFDEMO01,20.00,,980.00",
                "02/03/2026,02/03/2026,DEMO SALARY,REFDEMO02,,\"1,00,000.50\",\"1,00,980.50\"");

        ParseResult lf = aster.parse(StatementFile.ofText("lf.csv", String.join("\n", lines) + "\n"), ACCOUNT);
        ParseResult crlf = aster.parse(StatementFile.ofText("crlf.csv", String.join("\r\n", lines) + "\r\n"), ACCOUNT);

        assertThat(crlf).isEqualTo(lf);
        assertThat(lf.errors()).isEmpty();
        assertThat(lf.rows()).extracting(ParsedRow::lineNumber).containsExactly(2, 3);
        assertThat(lf.rows().get(1).transaction().amount().toBigDecimal())
                .isEqualByComparingTo(new BigDecimal("100000.50"));
    }

    @Test
    void a_utf8_bom_before_a_crlf_header_is_ignored_and_the_format_is_detected() {
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] body = (KESTREL_HEADER + "\r\n02-Mar-2026,DEMO STORE,KSBREF1,349.00,DR,0\r\n")
                .getBytes(StandardCharsets.UTF_8);
        byte[] content = Arrays.copyOf(bom, bom.length + body.length);
        System.arraycopy(body, 0, content, bom.length, body.length);

        StatementFile file = StatementFile.of("bom.csv", content);

        assertThat(registry.select(file, null)).isSameAs(kestrel);
        assertThat(kestrel.parse(file, ACCOUNT).rows()).singleElement()
                .satisfies(row -> assertThat(row.transaction().reference()).isEqualTo("KSBREF1"));
    }

    @Test
    void utf16_files_are_refused_as_not_utf8() {
        byte[] utf16 = (KESTREL_HEADER + "\n").getBytes(StandardCharsets.UTF_16);

        assertThatThrownBy(() -> StatementFile.of("utf16.csv", utf16))
                .isInstanceOf(ImportRejectedException.class);
    }

    @Test
    void blank_whitespace_only_and_all_empty_rows_are_skipped_without_errors() {
        String statement = ASTER_HEADER + "\n"
                + "\n"
                + "01/03/2026,01/03/2026,DEMO CHAI POINT,REFDEMO01,20.00,,980.00\n"
                + "   \n"
                + ",,,,,,\n"
                + "\n\n\n";

        ParseResult result = aster.parse(StatementFile.ofText("s.csv", statement), ACCOUNT);

        assertThat(result.errors()).isEmpty();
        assertThat(result.rows()).hasSize(1);
    }

    @Test
    void a_header_only_statement_has_no_rows_and_no_errors() {
        ParseResult result = aster.parse(StatementFile.ofText("s.csv", ASTER_HEADER + "\n"), ACCOUNT);

        assertThat(result.rows()).isEmpty();
        assertThat(result.errors()).isEmpty();
    }

    // ---------------------------------------------------------------- quoting

    @Test
    void quoted_cells_keep_commas_escaped_quotes_and_embedded_newlines() {
        String statement = KESTREL_HEADER + "\n"
                + "18-Mar-2026,\"FUEL STATION DEMO, HSR\nLAYOUT\",KSBREF1,\"3,000.00\",DR,0\n"
                + "19-Mar-2026,\"DEMO \"\"QUOTED\"\" STORE\",KSBREF2,10.00,DR,0\n";

        ParseResult result = kestrel.parse(StatementFile.ofText("s.csv", statement), ACCOUNT);

        assertThat(result.errors()).isEmpty();
        assertThat(result.rows()).extracting(row -> row.transaction().description())
                .containsExactly("FUEL STATION DEMO, HSR\nLAYOUT", "DEMO \"QUOTED\" STORE");
        assertThat(result.rows().get(0).transaction().amount().toBigDecimal())
                .isEqualByComparingTo(new BigDecimal("3000.00"));
        // Documented: line numbers count records, so a cell spanning two lines shifts later rows by one.
        assertThat(result.rows()).extracting(ParsedRow::lineNumber).containsExactly(2, 3);
    }

    // ---------------------------------------------------------------- headers

    @Test
    void header_matching_ignores_case_quotes_and_surrounding_spaces() {
        String shouting = "TXN DATE, VALUE DATE ,\"Description\",REF NO./CHEQUE NO.,debit,CREDIT,Balance\n"
                + "01/03/2026,01/03/2026,DEMO CHAI POINT,REFDEMO01,20.00,,980.00\n";

        StatementFile file = StatementFile.ofText("s.csv", shouting);

        assertThat(registry.select(file, null)).isSameAs(aster);
        assertThat(aster.parse(file, ACCOUNT).rows()).hasSize(1);
    }

    @Test
    void headers_with_extra_missing_or_reordered_columns_are_not_recognised() {
        for (String header : List.of(
                ASTER_HEADER + ",",                                                         // trailing empty column
                ASTER_HEADER + ",Branch",                                                   // extra column
                "Txn Date,Value Date,Description,Ref No./Cheque No.,Debit,Credit",          // missing column
                "Value Date,Txn Date,Description,Ref No./Cheque No.,Debit,Credit,Balance")) { // reordered
            StatementFile file = StatementFile.ofText("s.csv", header + "\n01/03/2026,x\n");
            assertThatThrownBy(() -> registry.select(file, null))
                    .as(header)
                    .isInstanceOf(ImportRejectedException.class)
                    .hasMessageStartingWith("Unrecognised statement format.");
        }
    }

    @Test
    void the_header_may_follow_at_most_fourteen_preamble_lines() {
        String row = "\n01/03/2026,01/03/2026,DEMO CHAI POINT,REFDEMO01,20.00,,980.00\n";
        String fourteen = "Aster Demo Bank preamble line\n".repeat(14) + ASTER_HEADER + row;
        String fifteen = "Aster Demo Bank preamble line\n".repeat(15) + ASTER_HEADER + row;

        ParseResult result = aster.parse(StatementFile.ofText("s.csv", fourteen), ACCOUNT);
        assertThat(result.rows()).extracting(ParsedRow::lineNumber).containsExactly(16);
        assertThat(aster.supports(StatementFile.ofText("s.csv", fifteen))).isFalse();
        assertThatThrownBy(() -> aster.parse(StatementFile.ofText("s.csv", fifteen), ACCOUNT))
                .isInstanceOf(ImportRejectedException.class);
    }

    // ---------------------------------------------------------------- column counts

    @Test
    void rows_with_extra_or_missing_columns_become_row_errors() {
        String statement = ASTER_HEADER + "\n"
                + "01/03/2026,01/03/2026,DEMO A,REFDEMO01,20.00,,980.00,EXTRA\n"
                + "02/03/2026,02/03/2026,DEMO B,REFDEMO02,20.00,\n"
                + "03/03/2026,03/03/2026,DEMO C,REFDEMO03,20.00,,940.00\n";

        ParseResult result = aster.parse(StatementFile.ofText("s.csv", statement), ACCOUNT);

        assertThat(result.errors()).containsExactly(
                new RowError(2, "Expected 7 columns but found 8."),
                new RowError(3, "Expected 7 columns but found 6."));
        assertThat(result.rows()).extracting(ParsedRow::lineNumber).containsExactly(4);
    }

    // ---------------------------------------------------------------- dates

    @Test
    void aster_dates_on_month_year_and_leap_boundaries_are_exact() {
        String statement = ASTER_HEADER + "\n"
                + asterDebit("31/12/2025", "R1") + asterDebit("01/01/2026", "R2") + asterDebit("31/01/2026", "R3")
                + asterDebit("01/02/2026", "R4") + asterDebit("28/02/2026", "R5") + asterDebit("29/02/2028", "R6");

        ParseResult result = aster.parse(StatementFile.ofText("s.csv", statement), ACCOUNT);

        assertThat(result.errors()).isEmpty();
        assertThat(result.rows()).extracting(row -> row.transaction().date()).containsExactly(
                LocalDate.of(2025, 12, 31), LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31),
                LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28), LocalDate.of(2028, 2, 29));
    }

    @Test
    void aster_impossible_short_or_two_digit_year_dates_are_row_errors() {
        List<String> bad = List.of("29/02/2026", "31/04/2026", "00/03/2026", "01/13/2026", "1/3/2026", "01/03/26",
                "2026-03-01", "01-03-2026");
        StringBuilder statement = new StringBuilder(ASTER_HEADER).append('\n');
        bad.forEach(date -> statement.append(asterDebit(date, "R")));

        ParseResult result = aster.parse(StatementFile.ofText("s.csv", statement.toString()), ACCOUNT);

        assertThat(result.rows()).isEmpty();
        assertThat(result.errors()).hasSize(bad.size())
                .allSatisfy(error -> assertThat(error.message()).isEqualTo("Txn Date is not a valid date."));
    }

    @Test
    void kestrel_dates_accept_any_month_case_but_reject_impossible_or_short_forms() {
        String statement = KESTREL_HEADER + "\n"
                + "31-jan-2026,DEMO A,R1,1.00,DR,0\n"
                + "01-FEB-2026,DEMO B,R2,1.00,DR,0\n"
                + "29-Feb-2028,DEMO C,R3,1.00,DR,0\n"
                + "29-Feb-2026,DEMO D,R4,1.00,DR,0\n"
                + "5-Mar-2026,DEMO E,R5,1.00,DR,0\n"
                + "05-March-2026,DEMO F,R6,1.00,DR,0\n"
                + "05-Mar-26,DEMO G,R7,1.00,DR,0\n";

        ParseResult result = kestrel.parse(StatementFile.ofText("s.csv", statement), ACCOUNT);

        assertThat(result.rows()).extracting(row -> row.transaction().date()).containsExactly(
                LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 1), LocalDate.of(2028, 2, 29));
        assertThat(result.errors()).extracting(RowError::lineNumber).containsExactly(5, 6, 7, 8);
        assertThat(result.errors()).extracting(RowError::message).containsOnly("Date is not a valid date.");
    }

    // ---------------------------------------------------------------- amounts and direction

    @Test
    void aster_amount_cells_reject_signs_zero_extra_decimals_and_the_cap() {
        String statement = ASTER_HEADER + "\n"
                + asterRow("R1", "-100.00", "") + asterRow("R2", "0.00", "") + asterRow("R3", "100.005", "")
                + asterRow("R4", "1000000000000", "") + asterRow("R5", "", "100 CR")
                + asterRow("R6", "₹1,00,000.50", "") + asterRow("R7", "", "Rs. 0.01");

        ParseResult result = aster.parse(StatementFile.ofText("s.csv", statement), ACCOUNT);

        assertThat(result.errors()).containsExactly(
                new RowError(2, "Debit is not a valid positive amount."),
                new RowError(3, "Debit is not a valid positive amount."),
                new RowError(4, "Debit is not a valid positive amount."),
                new RowError(5, "Debit is not a valid positive amount."),
                new RowError(6, "Credit is not a valid positive amount."));
        assertThat(result.rows()).hasSize(2);
        assertThat(result.rows().get(0).transaction().direction()).isEqualTo(DEBIT);
        assertThat(result.rows().get(0).transaction().amount().toBigDecimal())
                .isEqualByComparingTo(new BigDecimal("100000.50"));
        assertThat(result.rows().get(1).transaction().direction()).isEqualTo(CREDIT);
        assertThat(result.rows().get(1).transaction().amount().toBigDecimal())
                .isEqualByComparingTo(new BigDecimal("0.01"));
    }

    @Test
    void kestrel_direction_marker_must_be_dr_or_cr_in_any_case() {
        String statement = KESTREL_HEADER + "\n"
                + "01-Mar-2026,DEMO A,R1,10.00, cr ,0\n"
                + "01-Mar-2026,DEMO B,R2,10.00,Dr,0\n"
                + "01-Mar-2026,DEMO C,R3,10.00,Dr.,0\n"
                + "01-Mar-2026,DEMO D,R4,10.00,D,0\n"
                + "01-Mar-2026,DEMO E,R5,10.00,DEBIT,0\n"
                + "01-Mar-2026,DEMO F,R6,10.00,,0\n"
                + "01-Mar-2026,DEMO G,R7,10.00 DR,DR,0\n"
                + "01-Mar-2026,DEMO H,R8,-10.00,CR,0\n";

        ParseResult result = kestrel.parse(StatementFile.ofText("s.csv", statement), ACCOUNT);

        assertThat(result.rows()).extracting(row -> row.transaction().direction()).containsExactly(CREDIT, DEBIT);
        assertThat(result.errors()).containsExactly(
                new RowError(4, "Dr/Cr must be DR or CR."),
                new RowError(5, "Dr/Cr must be DR or CR."),
                new RowError(6, "Dr/Cr must be DR or CR."),
                new RowError(7, "Dr/Cr must be DR or CR."),
                new RowError(8, "Amount (INR) is not a valid positive amount."),
                new RowError(9, "Amount (INR) is not a valid positive amount."));
    }

    // ---------------------------------------------------------------- text cell limits

    @Test
    void description_and_reference_length_limits_are_exact() {
        String statement = KESTREL_HEADER + "\n"
                + "01-Mar-2026," + "D".repeat(500) + ",R1,1.00,DR,0\n"
                + "01-Mar-2026," + "D".repeat(501) + ",R2,1.00,DR,0\n"
                + "01-Mar-2026,DEMO,  " + "R".repeat(100) + "  ,1.00,DR,0\n"
                + "01-Mar-2026,DEMO," + "R".repeat(101) + ",1.00,DR,0\n";

        ParseResult result = kestrel.parse(StatementFile.ofText("s.csv", statement), ACCOUNT);

        assertThat(result.rows()).extracting(ParsedRow::lineNumber).containsExactly(2, 4);
        assertThat(result.rows().get(1).transaction().reference()).isEqualTo("R".repeat(100));
        assertThat(result.errors()).containsExactly(
                new RowError(3, "Description is longer than 500 characters."),
                new RowError(5, "Reference is longer than 100 characters."));
    }

    // ---------------------------------------------------------------- caps

    @Test
    void exactly_the_row_cap_is_accepted_and_footer_and_blank_lines_do_not_count() {
        StringBuilder statement = new StringBuilder(KESTREL_HEADER).append('\n');
        for (int i = 0; i < ImportLimits.MAX_ROWS; i++) {
            statement.append("01-Mar-2026,R,,1.00,DR,0\n");
        }
        statement.append("\n\n*** End of statement ***\n");

        ParseResult result = kestrel.parse(StatementFile.ofText("cap.csv", statement.toString()), ACCOUNT);

        assertThat(result.rows()).hasSize(ImportLimits.MAX_ROWS);
        assertThat(result.errors()).isEmpty();
    }

    @Test
    void a_file_of_exactly_the_byte_cap_is_accepted() {
        byte[] content = new byte[ImportLimits.MAX_FILE_BYTES];
        Arrays.fill(content, (byte) 'a');

        assertThatCode(() -> StatementFile.of("cap.csv", content)).doesNotThrowAnyException();
    }

    @Test
    void a_line_of_exactly_the_length_cap_is_read_and_one_more_character_rejects_the_file() {
        String prefix = "01/03/2026,01/03/2026,DEMO CHAI POINT,REFDEMO01,20.00,,";
        String atCap = prefix + "9".repeat(ImportLimits.MAX_LINE_LENGTH - prefix.length());
        String overCap = prefix + "9".repeat(ImportLimits.MAX_LINE_LENGTH - prefix.length() + 1);

        ParseResult result = aster.parse(StatementFile.ofText("s.csv", ASTER_HEADER + "\n" + atCap + "\n"), ACCOUNT);
        assertThat(result.rows()).hasSize(1);
        assertThatThrownBy(() -> aster.parse(StatementFile.ofText("s.csv", ASTER_HEADER + "\n" + overCap + "\n"),
                ACCOUNT))
                .isInstanceOf(ImportRejectedException.class)
                .hasMessage("The statement has a line longer than 4000 characters.");
    }

    // ---------------------------------------------------------------- helpers

    private static String asterDebit(String date, String reference) {
        return date + "," + date + ",DEMO STORE," + reference + ",10.00,,0\n";
    }

    private static String asterRow(String reference, String debit, String credit) {
        return "01/03/2026,01/03/2026,DEMO STORE," + reference + "," + quote(debit) + "," + quote(credit) + ",0\n";
    }

    private static String quote(String cell) {
        return cell.contains(",") ? "\"" + cell + "\"" : cell;
    }
}
