package com.centsible.core.importing;

import com.centsible.core.importing.ParseResult.ParsedRow;
import com.centsible.core.importing.ParseResult.RowError;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.money.Money;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Shared machinery for PDF statements, read from the text {@link PdfTextExtractor} produced. The fictional banks'
 * PDFs print one transaction per line with cells separated by {@code |}, under a header line that repeats on every
 * page. Lines without a separator (bank name, page numbers, footers) are skipped; a line with the wrong number of
 * cells or an unreadable cell becomes a {@link RowError}, never a failed file.
 *
 * <p>Cell rules (dates, amounts, descriptions, references) are the same as the bank's CSV format and reuse the
 * {@link CsvStatementParser} helpers. Line numbers are 1-based lines of the extracted text.
 */
public abstract class PdfStatementParser implements StatementParser {

    static final String SEPARATOR = "|";

    /** Text that identifies the bank, expected near the top of the first page. */
    protected abstract String bankMarker();

    /** The exact column names, in order (compared case-insensitively, trimmed). */
    protected abstract List<String> header();

    /** Maps one row's stripped cells (exactly {@code header().size()} of them) to a transaction. */
    protected abstract NormalizedTransaction toTransaction(List<String> cells, UUID accountId);

    @Override
    public boolean supports(StatementFile file) {
        if (file.kind() != StatementFile.Kind.PDF) {
            return false;
        }
        List<String> top = file.lines().subList(0, Math.min(file.lines().size(), CsvStatementParser.MAX_PREAMBLE_LINES));
        boolean marked = top.stream().anyMatch(line -> line.toUpperCase(Locale.ROOT).contains(bankMarker()));
        return marked && top.stream().anyMatch(this::isHeader);
    }

    @Override
    public ParseResult parse(StatementFile file, UUID accountId) {
        if (!supports(file)) {
            throw new ImportRejectedException("The file is not a " + displayName() + " statement.");
        }
        List<ParsedRow> rows = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        boolean inTable = false;
        int dataRows = 0;
        List<String> lines = file.lines();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            int lineNumber = i + 1;
            if (line.length() > ImportLimits.MAX_LINE_LENGTH) {
                throw new ImportRejectedException("The statement has a line longer than "
                        + ImportLimits.MAX_LINE_LENGTH + " characters.");
            }
            if (isHeader(line)) {
                inTable = true;
                continue;
            }
            if (!inTable || line.isBlank() || !line.contains(SEPARATOR)) {
                continue;
            }
            if (++dataRows > ImportLimits.MAX_ROWS) {
                throw new ImportRejectedException("The statement has more than " + ImportLimits.MAX_ROWS
                        + " rows; split it into smaller files.");
            }
            List<String> cells = cells(line);
            if (cells.size() != header().size()) {
                errors.add(new RowError(lineNumber, "Expected " + header().size() + " columns but found "
                        + cells.size() + "."));
                continue;
            }
            try {
                rows.add(new ParsedRow(lineNumber, toTransaction(cells, accountId)));
            } catch (CsvStatementParser.RowException e) {
                errors.add(new RowError(lineNumber, e.getMessage()));
            }
        }
        return new ParseResult(formatId(), rows, errors);
    }

    private boolean isHeader(String line) {
        List<String> cells = cells(line);
        if (cells.size() != header().size()) {
            return false;
        }
        for (int i = 0; i < cells.size(); i++) {
            if (!cells.get(i).equalsIgnoreCase(header().get(i))) {
                return false;
            }
        }
        return true;
    }

    private static List<String> cells(String line) {
        return Arrays.stream(line.split("\\|", -1)).map(String::strip).toList();
    }

    protected static NormalizedTransaction pdfRow(LocalDate date, Money amount, TransactionDirection direction,
                                                  String description, UUID accountId, String reference) {
        return new NormalizedTransaction(date, amount, direction, description, accountId, TransactionSource.PDF,
                reference);
    }
}
