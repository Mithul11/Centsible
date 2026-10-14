package com.centsible.core.importing.email;

import com.centsible.core.importing.email.BankAlert.AlertKind;
import com.centsible.core.importing.email.BankAlertFormat.AlertParseException;
import org.springframework.stereotype.Component;

import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Alerts from the fictional Kestrel Sample Bank ({@code noreply@kestrelsamplebank.example}). Dates are
 * {@code dd-MMM-yyyy}, amounts {@code INR 1,500.00}, accounts masked as {@code **0002}.
 */
@Component
public class KestrelAlertFormat implements BankAlertFormat {

    public static final String BANK_ID = "kestrel";

    private static final DateTimeFormatter DATE = new DateTimeFormatterBuilder().parseCaseInsensitive()
            .appendPattern("dd-MMM-uuuu").toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);
    private static final String AMOUNT = "INR ([0-9][0-9,]{0,20}\\.[0-9]{2})";
    private static final String ACCOUNT = "A/c \\*{2,12}([0-9]{4})";
    private static final String DATE_RE = "([0-9]{2}-[A-Za-z]{3}-[0-9]{4})";
    private static final String REF = "\\. Ref ([A-Za-z0-9]{1,100})\\.";

    private static final Pattern EMI = Pattern.compile("EMI " + AMOUNT + " debited from " + ACCOUNT + " on "
            + DATE_RE + " for Loan No \\*{2,12}([0-9]{4})" + REF);
    private static final Pattern TXN = Pattern.compile(AMOUNT + " (debited from|credited to) " + ACCOUNT + " on "
            + DATE_RE + "\\. Info: (.{1,500}?)" + REF);
    private static final Pattern BALANCE = Pattern.compile("Balance in " + ACCOUNT + " as of " + DATE_RE + ": " + AMOUNT);

    @Override
    public String bankId() {
        return BANK_ID;
    }

    @Override
    public String senderDomain() {
        return "kestrelsamplebank.example";
    }

    @Override
    public BankAlert parse(String text) {
        Matcher m = EMI.matcher(text);
        if (m.find()) {
            return new BankAlert(BANK_ID, AlertKind.EMI_DEBIT, BankAlertFormat.date(m.group(3), DATE),
                    BankAlertFormat.amount(m.group(1)), "EMI DEBIT - LOAN XX" + m.group(4),
                    BankAlertFormat.reference(m.group(5)), m.group(2), Set.of());
        }
        m = TXN.matcher(text);
        if (m.find()) {
            AlertKind kind = m.group(2).startsWith("debited") ? AlertKind.DEBIT : AlertKind.CREDIT;
            return new BankAlert(BANK_ID, kind, BankAlertFormat.date(m.group(4), DATE),
                    BankAlertFormat.amount(m.group(1)), BankAlertFormat.description(m.group(5)),
                    BankAlertFormat.reference(m.group(6)), m.group(3), Set.of());
        }
        m = BALANCE.matcher(text);
        if (m.find()) {
            return new BankAlert(BANK_ID, AlertKind.BALANCE, BankAlertFormat.date(m.group(2), DATE),
                    BankAlertFormat.amount(m.group(3)), "BALANCE ALERT", null, m.group(1), Set.of());
        }
        throw new AlertParseException("The alert text was not recognised.");
    }
}
