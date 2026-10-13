package com.centsible.core.importing;

import java.util.UUID;

/**
 * One bank's statement format. Add a bank by adding an implementation (a Spring component), never by adding
 * branches to an existing parser.
 *
 * <p>Implementations must treat the content as untrusted: tolerate malformed rows by reporting a
 * {@link ParseResult.RowError} for that row and carrying on, enforce {@link ImportLimits}, and never put cell
 * contents in error messages or logs (they may hold account or card numbers).
 */
public interface StatementParser {

    /** Stable identifier, e.g. {@code "aster-csv"}; clients may pass it to force a format. */
    String formatId();

    /** Human-readable name of the (fictional) bank and format. */
    String displayName();

    /** Whether this parser recognises the statement, usually from its header line. Must be cheap and safe. */
    boolean supports(StatementFile file);

    /** Parses every data row. Rows that cannot be read become row errors; the rest are returned. */
    ParseResult parse(StatementFile file, UUID accountId);
}
