package com.centsible.core.importing;

import com.centsible.core.money.Money;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * "Kestrel Sample Bank" PDF statement (fictional). Columns {@code Date | Narration | Chq/Ref Number | Amount (INR) |
 * Dr/Cr | Closing Balance}; the same cell rules as {@link KestrelBankCsvParser}: {@code dd-MMM-yyyy}, DR/CR marker.
 */
@Component
public class KestrelBankPdfParser extends PdfStatementParser {

    public static final String FORMAT_ID = "kestrel-pdf";

    static final String MARKER = "KESTREL SAMPLE BANK";

    static final List<String> HEADER = List.of("Date", "Narration", "Chq/Ref Number", "Amount (INR)", "Dr/Cr",
            "Closing Balance");

    @Override
    public String formatId() {
        return FORMAT_ID;
    }

    @Override
    public String displayName() {
        return "Kestrel Sample Bank (PDF)";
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
        LocalDate date = CsvStatementParser.date(cells.get(0), KestrelBankCsvParser.DATE, "Date");
        String description = CsvStatementParser.description(cells.get(1));
        String reference = CsvStatementParser.reference(cells.get(2));
        Money amount = CsvStatementParser.amount(cells.get(3), "Amount (INR)");
        TransactionDirection direction = switch (cells.get(4).toUpperCase(Locale.ROOT)) {
            case "DR" -> TransactionDirection.DEBIT;
            case "CR" -> TransactionDirection.CREDIT;
            default -> throw new CsvStatementParser.RowException("Dr/Cr must be DR or CR.");
        };
        return pdfRow(date, amount, direction, description, accountId, reference);
    }
}
