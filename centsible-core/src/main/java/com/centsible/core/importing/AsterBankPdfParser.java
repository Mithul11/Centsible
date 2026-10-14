package com.centsible.core.importing;

import com.centsible.core.money.Money;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * "Aster Demo Bank" PDF statement (fictional). Columns {@code Txn Date | Description | Ref No. | Debit | Credit |
 * Balance}; the same cell rules as {@link AsterBankCsvParser}: {@code dd/MM/yyyy}, exactly one of Debit or Credit.
 */
@Component
public class AsterBankPdfParser extends PdfStatementParser {

    public static final String FORMAT_ID = "aster-pdf";

    static final String MARKER = "ASTER DEMO BANK";

    static final List<String> HEADER = List.of("Txn Date", "Description", "Ref No.", "Debit", "Credit", "Balance");

    @Override
    public String formatId() {
        return FORMAT_ID;
    }

    @Override
    public String displayName() {
        return "Aster Demo Bank (PDF)";
    }

    @Override
    protected String bankMarker() {
        return MARKER;
    }

    @Override
    protected List<String> header() {
        return HEADER;
    }

    @Override
    protected NormalizedTransaction toTransaction(List<String> cells, UUID accountId) {
        LocalDate date = CsvStatementParser.date(cells.get(0), AsterBankCsvParser.DATE, "Txn Date");
        String description = CsvStatementParser.description(cells.get(1));
        String reference = CsvStatementParser.reference(cells.get(2));
        String debit = cells.get(3);
        String credit = cells.get(4);
        boolean hasDebit = !debit.isBlank();
        boolean hasCredit = !credit.isBlank();
        if (hasDebit == hasCredit) {
            throw new CsvStatementParser.RowException(hasDebit ? "Both Debit and Credit are filled."
                    : "Neither Debit nor Credit is filled.");
        }
        Money amount = hasDebit ? CsvStatementParser.amount(debit, "Debit") : CsvStatementParser.amount(credit, "Credit");
        return pdfRow(date, amount, hasDebit ? TransactionDirection.DEBIT : TransactionDirection.CREDIT, description,
                accountId, reference);
    }
}
