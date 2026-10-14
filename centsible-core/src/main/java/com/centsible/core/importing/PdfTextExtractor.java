package com.centsible.core.importing;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;

/**
 * Opens an uploaded PDF statement and extracts its text, so the bank's {@link PdfStatementParser} can read it.
 *
 * <p><b>Passwords</b> are used once, in memory, to open the document: the caller's {@code char[]} is wiped
 * before this method returns, whatever the outcome. The password is never stored, logged, put in an exception
 * message or chained cause, or included in any fingerprint. PDFBox's API takes a {@code String}, so a short-lived
 * copy exists only for the duration of the {@code Loader.loadPDF} call.
 *
 * <p><b>Limits</b>: the file size cap of {@link ImportLimits#MAX_FILE_BYTES}, at most
 * {@link ImportLimits#MAX_PDF_PAGES} pages and {@link ImportLimits#MAX_PDF_TEXT_CHARS} characters of text.
 */
public final class PdfTextExtractor {

    private static final byte[] MAGIC = {'%', 'P', 'D', 'F', '-'};

    private PdfTextExtractor() {
    }

    /** Whether the bytes start with the PDF signature. Cheap; does not parse anything. */
    public static boolean looksLikePdf(byte[] content) {
        return content != null && content.length >= MAGIC.length
                && Arrays.equals(content, 0, MAGIC.length, MAGIC, 0, MAGIC.length);
    }

    /**
     * @param password may be null for unprotected PDFs; always wiped before returning
     * @throws PdfPasswordException    the document is encrypted and the password is missing or wrong
     * @throws ImportRejectedException the file is empty, too large, not a PDF, or over the page or text caps
     */
    public static StatementFile extract(String fileName, byte[] content, char[] password) {
        try {
            Objects.requireNonNull(content, "content");
            if (content.length == 0) {
                throw new ImportRejectedException("The statement file is empty.");
            }
            if (content.length > ImportLimits.MAX_FILE_BYTES) {
                throw new ImportRejectedException("The statement file is larger than "
                        + (ImportLimits.MAX_FILE_BYTES / 1024) + " KiB.");
            }
            if (!looksLikePdf(content)) {
                throw new ImportRejectedException("The statement file is not a PDF.");
            }
            if (password != null && password.length > ImportLimits.MAX_PDF_PASSWORD_LENGTH) {
                throw new PdfPasswordException();
            }
            try (PDDocument document = open(content, password)) {
                return StatementFile.ofPdfText(fileName, text(document));
            } catch (IOException e) {
                throw new ImportRejectedException("The statement file could not be read as a PDF.");
            }
        } finally {
            if (password != null) {
                Arrays.fill(password, '\0');
            }
        }
    }

    private static PDDocument open(byte[] content, char[] password) throws IOException {
        try {
            return Loader.loadPDF(content, password == null ? "" : new String(password));
        } catch (InvalidPasswordException e) {
            throw new PdfPasswordException();
        }
    }

    private static String text(PDDocument document) throws IOException {
        if (document.getNumberOfPages() > ImportLimits.MAX_PDF_PAGES) {
            throw new ImportRejectedException("The PDF has more than " + ImportLimits.MAX_PDF_PAGES
                    + " pages; split it into smaller statements.");
        }
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setSortByPosition(true);
        stripper.setLineSeparator("\n");
        String text = stripper.getText(document);
        if (text.length() > ImportLimits.MAX_PDF_TEXT_CHARS) {
            throw new ImportRejectedException("The PDF has more than " + ImportLimits.MAX_PDF_TEXT_CHARS
                    + " characters of text.");
        }
        return text.replace("\r", "");
    }
}
