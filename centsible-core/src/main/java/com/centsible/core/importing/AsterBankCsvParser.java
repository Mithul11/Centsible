package com.centsible.core.importing;

import com.centsible.core.money.Money;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.UUID;

/**
 * "Aster Demo Bank" savings statement (a fictional bank invented for Centsible's test data).
 *
 * <ul>
 *   <li>Optional preamble lines (bank name, masked account number, period) before the header.</li>
 *   <li>Columns: {@code Txn Date, Value Date, Description, Ref No./Cheque No., Debit, Credit, Balance}.</li>
 *   <li>Dates are {@code dd/MM/yyyy}; the transaction date is used, the value date is ignored.</li>
 *   <li>Separate unsigned Debit and Credit columns; exactly one is filled per row.</li>
 *   <li>Amounts may use Indian digit grouping ({@code 1,32,450.00}).</li>
 * </ul>
 */
@Component
public class AsterBankCsvParser extends CsvStatementParser {

    public static final String FORMAT_ID = "aster-csv";

    private static final List<String> HEADER = List.of("Txn Date", "Value Date", "Description",
            "Ref No./Cheque No.", "Debit", "Credit", "Balance");

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu")
            .withResolverStyle(ResolverStyle.STRICT);

    @Override
    public String formatId() {
        return FORMAT_ID;
    }

    @Override
    public String displayName() {
        return "Aster Demo Bank (CSV)";
    }

    @Override
    protected List<String> header() {
        return HEADER;
    }

    @Override
    protected NormalizedTransaction toTransaction(CSVRecord record, UUID accountId) {
        LocalDate date = date(record.get(0), DATE, "Txn Date");
        String description = description(record.get(2));
        String reference = reference(record.get(3));
        String debit = record.get(4);
        String credit = record.get(5);
        boolean hasDebit = debit != null && !debit.isBlank();
        boolean hasCredit = credit != null && !credit.isBlank();
        if (hasDebit == hasCredit) {
            throw new RowException(hasDebit ? "Both Debit and Credit are filled." : "Neither Debit nor Credit is filled.");
        }
        Money amount = hasDebit ? amount(debit, "Debit") : amount(credit, "Credit");
        TransactionDirection direction = hasDebit ? TransactionDirection.DEBIT : TransactionDirection.CREDIT;
        return csvRow(date, amount, direction, description, accountId, reference);
    }
}
