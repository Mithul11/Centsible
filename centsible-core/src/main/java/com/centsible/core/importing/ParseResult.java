package com.centsible.core.importing;

import java.util.List;

/**
 * The outcome of parsing a statement: the rows that could be read, and one error per row that could not.
 *
 * @param formatId the parser that produced it
 */
public record ParseResult(String formatId, List<ParsedRow> rows, List<RowError> errors) {

    public ParseResult {
        rows = List.copyOf(rows);
        errors = List.copyOf(errors);
    }

    /** A successfully parsed row and the 1-based line it came from. */
    public record ParsedRow(int lineNumber, NormalizedTransaction transaction) {
    }

    /** A row that could not be read. The message describes the problem without echoing the cell contents. */
    public record RowError(int lineNumber, String message) {
    }
}
