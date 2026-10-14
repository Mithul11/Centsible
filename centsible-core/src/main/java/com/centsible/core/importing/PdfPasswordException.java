package com.centsible.core.importing;

/**
 * The PDF is encrypted and could not be opened with the supplied password (or none was supplied). The message
 * is fixed and generic: it never contains the password, and the PDF library's exception is not chained.
 */
public class PdfPasswordException extends ImportRejectedException {

    public static final String MESSAGE =
            "The PDF could not be opened. If it is password-protected, check the password and try again.";

    public PdfPasswordException() {
        super(MESSAGE);
    }
}
