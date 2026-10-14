package com.centsible.core.importing;

import com.centsible.core.importing.ParseResult.ParsedRow;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.seed.DemoPdfStatementWriter;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static com.centsible.core.importing.TransactionDirection.CREDIT;
import static com.centsible.core.importing.TransactionDirection.DEBIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfStatementParsersTest {

    private final StatementParsers parsers = new StatementParsers(List.of(new AsterBankCsvParser(),
            new KestrelBankCsvParser(), new AsterBankPdfParser(), new KestrelBankPdfParser()));
    private final UUID account = UUID.randomUUID();

    @Test
    void aster_pdf_sample_parses_exact_rows_and_reports_the_bad_row() {
        StatementFile file = PdfTextExtractor.extract("a.pdf", StatementSamples.bytes("aster-demo-bank-sample.pdf"), null);
        ParseResult result = parsers.select(file, null).parse(file, account);

        assertThat(result.formatId()).isEqualTo("aster-pdf");
        assertThat(result.rows()).extracting(r -> r.transaction().date(), r -> amount(r), r -> r.transaction().direction(),
                        r -> r.transaction().reference())
                .containsExactly(
                        row("2026-03-01", "85000.00", CREDIT, "NEFTDEMO00000001"),
                        row("2026-03-03", "486.00", DEBIT, "UPI600000000001"),
                        row("2026-03-05", "22000.00", DEBIT, "UPI600000000002"),
                        row("2026-03-10", "12450.00", DEBIT, "ACHDEMO0000010"),
                        row("2026-03-12", "2315.50", DEBIT, null),
                        row("2026-03-15", "5000.00", DEBIT, "ATMDEMO0000015"),
                        row("2026-03-20", "120.00", CREDIT, "UPI600000000003"));
        assertThat(result.rows().get(0).transaction().description())
                .isEqualTo("NEFT CR-ACME DEMO SOFTWARE PVT LTD-SALARY MAR 2026");
        assertThat(result.rows()).allSatisfy(r -> assertThat(r.transaction().source()).isEqualTo(TransactionSource.PDF));
        assertThat(result.errors()).singleElement()
                .satisfies(e -> assertThat(e.message()).isEqualTo("Txn Date is not a valid date."));
    }

    @Test
    void protected_kestrel_sample_opens_with_the_right_password() {
        char[] password = DemoPdfStatementWriter.KESTREL_SAMPLE_PASSWORD.toCharArray();
        StatementFile file = PdfTextExtractor.extract("k.pdf", StatementSamples.bytes("kestrel-sample-bank-protected.pdf"),
                password);
        ParseResult result = parsers.select(file, null).parse(file, account);

        assertThat(password).containsOnly('\0');
        assertThat(result.formatId()).isEqualTo("kestrel-pdf");
        assertThat(result.errors()).isEmpty();
        assertThat(result.rows()).extracting(r -> r.transaction().date(), r -> amount(r), r -> r.transaction().direction(),
                        r -> r.transaction().reference())
                .containsExactly(
                        row("2026-03-02", "349.00", DEBIT, "700000000001"),
                        row("2026-03-04", "649.00", DEBIT, "KSB0000000004"),
                        row("2026-03-07", "1500.00", CREDIT, "IMPSDEMO0007"),
                        row("2026-03-11", "212.40", DEBIT, "700000000002"),
                        row("2026-03-18", "3000.00", DEBIT, null),
                        row("2026-03-25", "102345.67", CREDIT, "KSB0000000025"));
        assertThat(result.rows().get(4).transaction().description()).isEqualTo("FUEL STATION DEMO, HSR LAYOUT");
    }

    @Test
    void wrong_or_missing_password_fails_generically_and_wipes_the_array() {
        byte[] pdf = StatementSamples.bytes("kestrel-sample-bank-protected.pdf");
        char[] wrong = "wrong-guess-77".toCharArray();

        assertThatThrownBy(() -> PdfTextExtractor.extract("k.pdf", pdf, wrong))
                .isInstanceOf(PdfPasswordException.class)
                .hasMessage(PdfPasswordException.MESSAGE)
                .hasNoCause();
        assertThat(wrong).containsOnly('\0');
        assertThatThrownBy(() -> PdfTextExtractor.extract("k.pdf", pdf, null))
                .isInstanceOf(PdfPasswordException.class).hasMessage(PdfPasswordException.MESSAGE);
    }

    @Test
    void pdf_text_is_never_taken_by_csv_parsers_and_csv_never_by_pdf_parsers() {
        StatementFile pdf = PdfTextExtractor.extract("a.pdf", StatementSamples.bytes("aster-demo-bank-sample.pdf"), null);
        assertThat(new AsterBankCsvParser().supports(pdf)).isFalse();
        assertThat(new AsterBankPdfParser().supports(StatementSamples.file(StatementSamples.ASTER_SAMPLE))).isFalse();
        assertThatThrownBy(() -> new KestrelBankPdfParser().parse(pdf, account))
                .isInstanceOf(ImportRejectedException.class);
    }

    @Test
    void multi_page_statement_repeats_header_and_skips_page_footers() {
        List<String> rows = java.util.stream.IntStream.rangeClosed(1, 95)
                .mapToObj(i -> "01/04/2026 | ROW " + i + " | REF" + i + " | 1.00 |  | 0.00").toList();
        byte[] pdf = DemoPdfStatementWriter.write(DemoPdfStatementWriter.ASTER_PREAMBLE,
                DemoPdfStatementWriter.ASTER_HEADER, rows, null);
        ParseResult result = new AsterBankPdfParser().parse(PdfTextExtractor.extract("m.pdf", pdf, null), account);

        assertThat(result.rows()).hasSize(95);
        assertThat(result.errors()).isEmpty();
    }

    @Test
    void caps_and_non_pdf_input_are_rejected() {
        assertThatThrownBy(() -> PdfTextExtractor.extract("x.pdf", "not a pdf".getBytes(), null))
                .isInstanceOf(ImportRejectedException.class).hasMessage("The statement file is not a PDF.");
        assertThatThrownBy(() -> PdfTextExtractor.extract("x.pdf", new byte[0], null))
                .hasMessage("The statement file is empty.");
        byte[] big = new byte[ImportLimits.MAX_FILE_BYTES + 1];
        System.arraycopy("%PDF-".getBytes(), 0, big, 0, 5);
        assertThatThrownBy(() -> PdfTextExtractor.extract("x.pdf", big, null)).hasMessageContaining("larger than");
        assertThatThrownBy(() -> PdfTextExtractor.extract("x.pdf", "%PDF-1.7 garbage".getBytes(), null))
                .hasMessage("The statement file could not be read as a PDF.");
        List<String> many = java.util.Collections.nCopies(
                (ImportLimits.MAX_PDF_PAGES + 1) * 40, "01/04/2026 | X | R | 1.00 |  | 0.00");
        byte[] tooManyPages = DemoPdfStatementWriter.write(List.of("ASTER DEMO BANK"),
                DemoPdfStatementWriter.ASTER_HEADER, many, null);
        assertThatThrownBy(() -> PdfTextExtractor.extract("x.pdf", tooManyPages, null))
                .hasMessageContaining("more than " + ImportLimits.MAX_PDF_PAGES + " pages");
    }

    private static BigDecimal amount(ParsedRow row) {
        return row.transaction().amount().toBigDecimal().setScale(2, java.math.RoundingMode.UNNECESSARY);
    }

    private static org.assertj.core.groups.Tuple row(String date, String amount, TransactionDirection direction,
                                                     String reference) {
        return org.assertj.core.groups.Tuple.tuple(LocalDate.parse(date), new BigDecimal(amount), direction, reference);
    }
}
