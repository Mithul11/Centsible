package com.centsible.core.seed;

import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.money.Money;
import com.centsible.core.seed.DemoDataGenerator.DemoDataset;
import com.centsible.core.seed.DemoDataGenerator.DemoTransaction;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;

/**
 * Writes a demo dataset as an "Aster Demo Bank" CSV statement, so the seed can also be exercised through the
 * import preview. Every cell goes through {@link #cell}, which quotes as needed and neutralises spreadsheet
 * formula injection (a cell starting with {@code = + - @}, tab or carriage return is prefixed with an apostrophe).
 *
 * <p>Run {@code main} with an output path to regenerate {@code seed/demo/aster-demo-6-months.csv}.
 */
public final class DemoStatementWriter {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu");

    private DemoStatementWriter() {
    }

    public static String toCsv(DemoDataset dataset) {
        StringBuilder out = new StringBuilder();
        out.append("Aster Demo Bank - Savings Account Statement (SYNTHETIC DEMO DATA - NOT A REAL BANK)\n");
        out.append("Account Number,XXXXXXXX0001\n\n");
        out.append("Txn Date,Value Date,Description,Ref No./Cheque No.,Debit,Credit,Balance\n");
        BigDecimal balance = dataset.openingBalance().toBigDecimal();
        for (DemoTransaction row : dataset.transactions()) {
            boolean debit = row.direction() == TransactionDirection.DEBIT;
            balance = debit ? balance.subtract(row.amount().toBigDecimal()) : balance.add(row.amount().toBigDecimal());
            String date = DATE.format(row.date());
            out.append(String.join(",", cell(date), cell(date), cell(row.description()), cell(row.reference()),
                    debit ? cell(plain(row.amount())) : "", debit ? "" : cell(plain(row.amount())),
                    cell(balance.setScale(2, RoundingMode.UNNECESSARY).toPlainString()))).append('\n');
        }
        return out.toString();
    }

    /** A CSV cell that is safe to open in a spreadsheet. */
    public static String cell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String safe = value;
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            safe = "'" + value;
        }
        if (safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r")) {
            safe = "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }

    private static String plain(Money amount) {
        return amount.toBigDecimal().setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    public static void main(String[] args) throws IOException {
        String csv = toCsv(DemoDataGenerator.generate());
        if (args.length == 0) {
            try (Writer writer = new OutputStreamWriter(System.out, StandardCharsets.UTF_8)) {
                writer.write(csv);
            }
            return;
        }
        Path target = Path.of(args[0]);
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        Files.writeString(target, csv, StandardCharsets.UTF_8);
    }
}
