package com.centsible.core.importing;

import com.centsible.core.money.Money;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * "Kestrel Sample Bank" account statement (a fictional bank invented for Centsible's test data).
 *
 * <ul>
 *   <li>Header on the first line: {@code Date, Narration, Chq/Ref Number, Amount (INR), Dr/Cr, Closing Balance}.</li>
 *   <li>Dates are {@code dd-MMM-yyyy} in English, any case ({@code 05-Mar-2026}, {@code 05-MAR-2026}).</li>
 *   <li>One unsigned Amount column plus a {@code DR}/{@code CR} marker for the direction.</li>
 *   <li>A trailing line starting with {@code ***} marks the end of the statement and is skipped.</li>
 * </ul>
 */
@Component
public class KestrelBankCsvParser extends CsvStatementParser {

    public static final String FORMAT_ID = "kestrel-csv";

    private static final List<String> HEADER = List.of("Date", "Narration", "Chq/Ref Number", "Amount (INR)",
            "Dr/Cr", "Closing Balance");

    private static final DateTimeFormatter DATE = new DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("dd-MMM-uuuu")
            .toFormatter(Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT);

    @Override
    public String formatId() {
        return FORMAT_ID;
    }

    @Override
    public String displayName() {
        return "Kestrel Sample Bank (CSV)";
    }

    @Override
    protected List<String> header() {
        return HEADER;
    }

    @Override
    protected boolean isFooter(CSVRecord record) {
        return record.size() > 0 && record.get(0).startsWith("***");
    }

    @Override
    protected NormalizedTransaction toTransaction(CSVRecord record, UUID accountId) {
        LocalDate date = date(record.get(0), DATE, "Date");
        String description = description(record.get(1));
        String reference = reference(record.get(2));
        Money amount = amount(record.get(3), "Amount (INR)");
        String marker = record.get(4).strip().toUpperCase(Locale.ROOT);
        TransactionDirection direction = switch (marker) {
            case "DR" -> TransactionDirection.DEBIT;
            case "CR" -> TransactionDirection.CREDIT;
            default -> throw new RowException("Dr/Cr must be DR or CR.");
        };
        return csvRow(date, amount, direction, description, accountId, reference);
    }
}
