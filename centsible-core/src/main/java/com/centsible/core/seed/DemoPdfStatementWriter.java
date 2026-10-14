package com.centsible.core.seed;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes synthetic PDF statements for the fictional Aster Demo Bank and Kestrel Sample Bank. Every name, account
 * number and reference is invented. Rows are printed one per line with {@code |} between cells; the header repeats
 * on each page, followed by a "Page x of y" footer.
 *
 * <p>Regenerate the samples (written to seed/statements and the core test resources):
 * <pre>java -cp centsible-core/target/classes:&lt;pdfbox jars&gt; com.centsible.core.seed.DemoPdfStatementWriter DIR</pre>
 */
public final class DemoPdfStatementWriter {

    /** Password of the protected Kestrel sample. A fabricated fixture for tests and demos, not a secret. */
    public static final String KESTREL_SAMPLE_PASSWORD = "kestrel-demo-0002";

    static final int ROWS_PER_PAGE = 40;

    public static final List<String> ASTER_PREAMBLE = List.of("ASTER DEMO BANK",
            "Savings Account Statement (SYNTHETIC SAMPLE - NOT A REAL BANK)",
            "Account Holder: Demo User    Account Number: XXXXXXXX0001", "Statement Period: 01/03/2026 to 31/03/2026");
    public static final String ASTER_HEADER = "Txn Date | Description | Ref No. | Debit | Credit | Balance";
    public static final List<String> ASTER_ROWS = List.of(
            "01/03/2026 | NEFT CR-ACME DEMO SOFTWARE PVT LTD-SALARY MAR 2026 | NEFTDEMO00000001 |  | 85,000.00 | 1,32,450.00",
            "03/03/2026 | UPI/600000000001/SWIGGY/swiggy.demo@okdemo | UPI600000000001 | 486.00 |  | 1,31,964.00",
            "05/03/2026 | UPI/600000000002/RENT MARCH/landlord.demo@okdemo | UPI600000000002 | 22,000.00 |  | 1,09,964.00",
            "10/03/2026 | ACH DR-NORTHWIND DEMO FINANCE-LOAN EMI | ACHDEMO0000010 | 12,450.00 |  | 97,514.00",
            "12/03/2026 | POS DEMO BIGBASKET BENGALURU |  | 2,315.50 |  | 95,198.50",
            "15/03/2026 | ATM WDL DEMO ATM 0001 | ATMDEMO0000015 | 5,000.00 |  | 90,198.50",
            "20/03/2026 | UPI/600000000003/REFUND SWIGGY/swiggy.demo@okdemo | UPI600000000003 |  | 120.00 | 90,318.50",
            "31/02/2026 | IMPOSSIBLE DATE ROW | ASTERPDFBAD01 | 10.00 |  | 90,308.50");

    public static final List<String> KESTREL_PREAMBLE = List.of("KESTREL SAMPLE BANK",
            "Account Statement (SYNTHETIC SAMPLE - NOT A REAL BANK)", "A/c No: **0002    Period: Mar 2026");
    public static final String KESTREL_HEADER = "Date | Narration | Chq/Ref Number | Amount (INR) | Dr/Cr | Closing Balance";
    public static final List<String> KESTREL_ROWS = List.of(
            "02-Mar-2026 | UPI-ZOMATO-zomato.demo@okdemo-700000000001 | 700000000001 | 349.00 | DR | 44,651.00",
            "04-MAR-2026 | NETFLIX DEMO SUBSCRIPTION | KSB0000000004 | 649.00 | DR | 44,002.00",
            "07-Mar-2026 | IMPS-P2P-RAVI DEMO-REIMBURSEMENT | IMPSDEMO0007 | 1,500.00 | CR | 45,502.00",
            "11-Mar-2026 | UPI-UBER DEMO-uber.demo@okdemo-700000000002 | 700000000002 | 212.40 | dr | 45,289.60",
            "18-Mar-2026 | FUEL STATION DEMO, HSR LAYOUT |  | 3,000.00 | DR | 42,289.60",
            "25-Mar-2026 | INTEREST CREDIT | KSB0000000025 | 1,02,345.67 | CR | 1,44,635.27");

    private DemoPdfStatementWriter() {
    }

    public static byte[] asterSample() {
        return write(ASTER_PREAMBLE, ASTER_HEADER, ASTER_ROWS, null);
    }

    public static byte[] kestrelProtectedSample() {
        return write(KESTREL_PREAMBLE, KESTREL_HEADER, KESTREL_ROWS, KESTREL_SAMPLE_PASSWORD);
    }

    /** A statement PDF; {@code password} (nullable) protects it with AES-256 as both user and owner password. */
    public static byte[] write(List<String> preamble, String header, List<String> rows, String password) {
        List<List<String>> pages = new ArrayList<>();
        for (int i = 0; i < Math.max(1, rows.size()); i += ROWS_PER_PAGE) {
            pages.add(rows.subList(Math.min(i, rows.size()), Math.min(i + ROWS_PER_PAGE, rows.size())));
        }
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (int p = 0; p < pages.size(); p++) {
                List<String> lines = new ArrayList<>(preamble);
                lines.add("");
                lines.add(header);
                lines.addAll(pages.get(p));
                lines.add("");
                lines.add("Page " + (p + 1) + " of " + pages.size());
                PDPage page = new PDPage(new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth()));
                document.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(font, 8);
                    content.setLeading(11);
                    content.newLineAtOffset(30, page.getMediaBox().getHeight() - 36);
                    for (String line : lines) {
                        content.showText(line);
                        content.newLine();
                    }
                    content.endText();
                }
            }
            if (password != null) {
                StandardProtectionPolicy policy = new StandardProtectionPolicy(password, password, new AccessPermission());
                policy.setEncryptionKeyLength(256);
                document.protect(policy);
            }
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write the sample PDF", e);
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            System.err.println("Usage: DemoPdfStatementWriter <output-dir>");
            System.exit(2);
        }
        Path dir = Path.of(args[0]);
        Files.createDirectories(dir);
        Files.write(dir.resolve("aster-demo-bank-sample.pdf"), asterSample());
        Files.write(dir.resolve("kestrel-sample-bank-protected.pdf"), kestrelProtectedSample());
    }
}
