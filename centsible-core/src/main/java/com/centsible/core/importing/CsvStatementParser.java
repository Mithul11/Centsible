package com.centsible.core.importing;

import com.centsible.core.importing.ParseResult.ParsedRow;
import com.centsible.core.importing.ParseResult.RowError;
import com.centsible.core.ledger.DedupKeys;
import com.centsible.core.ledger.TransactionLabels;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.money.Money;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Shared machinery for CSV statements: locating the header after an optional preamble (bank name, masked
 * account number, period), the size and row caps, and turning a bad row into a {@link RowError} instead of
 * failing the file. Subclasses describe one bank's columns and conventions in {@link #toTransaction}.
 *
 * <p>Line numbers in results are 1-based lines of the file; a quoted cell spanning lines shifts later numbers.
 */
public abstract class CsvStatementParser implements StatementParser {

    /** The header must appear within this many lines from the top. */
    static final int MAX_PREAMBLE_LINES = 15;

    /** The exact column names of this format, in order (compared case-insensitively, trimmed). */
    protected abstract List<String> header();

    /**
     * Maps one data record to a transaction. Throw {@link RowException} with a message that does not echo
     * cell contents when the row cannot be read.
     */
    protected abstract NormalizedTransaction toTransaction(CSVRecord record, UUID accountId);

    /** Rows to skip silently, such as a totals or end-of-statement line. */
    protected boolean isFooter(CSVRecord record) {
        return false;
    }

    @Override
    public boolean supports(StatementFile file) {
        return file.kind() == StatementFile.Kind.CSV && headerIndex(file) >= 0;
    }

    @Override
    public ParseResult parse(StatementFile file, UUID accountId) {
        int headerIndex = file.kind() == StatementFile.Kind.CSV ? headerIndex(file) : -1;
        if (headerIndex < 0) {
            throw new ImportRejectedException("The file is not a " + displayName() + " statement.");
        }
        for (String line : file.lines()) {
            if (line.length() > ImportLimits.MAX_LINE_LENGTH) {
                throw new ImportRejectedException("The statement has a line longer than "
                        + ImportLimits.MAX_LINE_LENGTH + " characters.");
            }
        }
        String body = String.join("\n", file.lines().subList(headerIndex, file.lines().size()));
        int headerLineNumber = headerIndex + 1;
        List<ParsedRow> rows = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .setAllowMissingColumnNames(false)
                .get();
        try (CSVParser parser = CSVParser.parse(new StringReader(body), format)) {
            Iterator<CSVRecord> records = parser.iterator();
            int dataRows = 0;
            while (true) {
                CSVRecord record;
                try {
                    if (!records.hasNext()) {
                        break;
                    }
                    record = records.next();
                } catch (UncheckedIOException | IllegalStateException malformed) {
                    errors.add(new RowError(headerLineNumber + (int) parser.getCurrentLineNumber(),
                            "Malformed CSV (for example an unclosed quote); the rest of the file was not read."));
                    break;
                }
                int lineNumber = headerLineNumber + (int) record.getRecordNumber();
                if (isBlank(record) || isFooter(record)) {
                    continue;
                }
                if (++dataRows > ImportLimits.MAX_ROWS) {
                    throw new ImportRejectedException("The statement has more than " + ImportLimits.MAX_ROWS
                            + " rows; split it into smaller files.");
                }
                if (record.size() != header().size()) {
                    errors.add(new RowError(lineNumber, "Expected " + header().size() + " columns but found "
                            + record.size() + "."));
                    continue;
                }
                try {
                    rows.add(new ParsedRow(lineNumber, toTransaction(record, accountId)));
                } catch (RowException e) {
                    errors.add(new RowError(lineNumber, e.getMessage()));
                }
            }
        } catch (IOException e) {
            throw new ImportRejectedException("The statement could not be read as CSV.");
        }
        return new ParseResult(formatId(), rows, errors);
    }

    // ------------------------------------------------------------------ helpers for subclasses

    protected static LocalDate date(String value, DateTimeFormatter formatter, String column) {
        if (value == null || value.isBlank()) {
            throw new RowException(column + " is missing.");
        }
        try {
            return LocalDate.parse(value.strip(), formatter);
        } catch (DateTimeParseException e) {
            throw new RowException(column + " is not a valid date.");
        }
    }

    protected static Money amount(String value, String column) {
        return AmountParser.parse(value)
                .orElseThrow(() -> new RowException(column + " is not a valid positive amount."));
    }

    protected static String description(String value) {
        if (value == null || value.isBlank()) {
            throw new RowException("Description is missing.");
        }
        String stripped = value.strip();
        if (stripped.length() > TransactionLabels.MAX_DESCRIPTION_LENGTH) {
            throw new RowException("Description is longer than " + TransactionLabels.MAX_DESCRIPTION_LENGTH
                    + " characters.");
        }
        return stripped;
    }

    protected static String reference(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (value.strip().length() > DedupKeys.MAX_REFERENCE_LENGTH) {
            throw new RowException("Reference is longer than " + DedupKeys.MAX_REFERENCE_LENGTH + " characters.");
        }
        return value.strip();
    }

    protected static NormalizedTransaction csvRow(LocalDate date, Money amount, TransactionDirection direction,
                                                  String description, UUID accountId, String reference) {
        return new NormalizedTransaction(date, amount, direction, description, accountId, TransactionSource.CSV,
                reference);
    }

    private int headerIndex(StatementFile file) {
        List<String> lines = file.lines();
        int limit = Math.min(lines.size(), MAX_PREAMBLE_LINES);
        for (int i = 0; i < limit; i++) {
            if (matchesHeader(lines.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private boolean matchesHeader(String line) {
        String[] cells = line.split(",", -1);
        List<String> expected = header();
        if (cells.length != expected.size()) {
            return false;
        }
        for (int i = 0; i < cells.length; i++) {
            String cell = cells[i].strip().replace("\"", "").toLowerCase(Locale.ROOT);
            if (!cell.equals(expected.get(i).toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isBlank(CSVRecord record) {
        for (String value : record) {
            if (value != null && !value.isBlank()) {
                return false;
            }
        }
        return true;
    }

    /** A single row could not be read. The message must not contain cell contents. */
    protected static final class RowException extends RuntimeException {
        public RowException(String message) {
            super(message, null, false, false);
        }
    }
}
