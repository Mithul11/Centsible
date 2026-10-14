package com.centsible.core.importing;

/** Caps on untrusted import input. Exceeding a cap rejects the whole input with a clear message. */
public final class ImportLimits {

    /** Largest statement file accepted, in bytes (1 MiB; a year of a busy account is well under this). */
    public static final int MAX_FILE_BYTES = 1024 * 1024;

    /** Most data rows read from one statement. */
    public static final int MAX_ROWS = 5_000;

    /** Most rows in one confirm or manual-preview request. */
    public static final int MAX_CONFIRM_ROWS = MAX_ROWS;

    /** Longest single CSV line considered (guards against one giant quoted cell). */
    public static final int MAX_LINE_LENGTH = 4_000;

    /** Most pages read from one PDF statement. */
    public static final int MAX_PDF_PAGES = 50;

    /** Most characters of text extracted from one PDF statement. */
    public static final int MAX_PDF_TEXT_CHARS = 300_000;

    /** Longest bank alert email body considered. */
    public static final int MAX_EMAIL_BODY_CHARS = 20_000;

    /** Longest PDF password accepted (it is never stored). */
    public static final int MAX_PDF_PASSWORD_LENGTH = 128;

    /** Longest chat entry. */
    public static final int MAX_CHAT_LENGTH = 200;

    private ImportLimits() {
    }
}
