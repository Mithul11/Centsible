package com.centsible.core.importing;

import com.centsible.core.safety.InjectionFlag;

import java.util.List;
import java.util.Set;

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

    /**
     * A successfully parsed row and the 1-based line it came from.
     *
     * @param sourceFlags injection flags found in the wider source (an email body), beyond the description
     */
    public record ParsedRow(int lineNumber, NormalizedTransaction transaction, Set<InjectionFlag> sourceFlags) {

        public ParsedRow {
            sourceFlags = sourceFlags == null ? Set.of() : Set.copyOf(sourceFlags);
        }

        public ParsedRow(int lineNumber, NormalizedTransaction transaction) {
            this(lineNumber, transaction, Set.of());
        }
    }

    /** A row that could not be read. The message describes the problem without echoing the cell contents. */
    public record RowError(int lineNumber, String message) {
    }
}
