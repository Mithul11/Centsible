package com.centsible.core.importing.email;

import com.centsible.core.importing.email.BankAlert.AlertKind;
import com.centsible.core.importing.email.BankAlertFormat.AlertParseException;
import org.springframework.stereotype.Component;

import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Alerts from the fictional Aster Demo Bank ({@code alerts@asterdemobank.example}). Dates are {@code dd/MM/yyyy},
 * amounts {@code Rs. 1,32,450.00}, accounts masked as {@code XXXXXXXX0001}.
 */
@Component
public class AsterAlertFormat implements BankAlertFormat {

    public static final String BANK_ID = "aster";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final String AMOUNT = "Rs\\.? ?([0-9][0-9,]{0,20}\\.[0-9]{2})";
    private static final String ACCOUNT = "X{2,12}([0-9]{4})";
    private static final String ON_DATE = " on ([0-9]{2}/[0-9]{2}/[0-9]{4})";
    private static final String REF = "\\. Ref No: ([A-Za-z0-9]{1,100})\\.";

    private static final Pattern EMI = Pattern.compile("EMI of " + AMOUNT + " for loan account " + ACCOUNT
            + " has been debited from your account " + ACCOUNT + ON_DATE + REF);
    private static final Pattern DEBIT = Pattern.compile(AMOUNT + " has been debited from your account " + ACCOUNT
            + ON_DATE + " towards (.{1,500}?)" + REF);
    private static final Pattern CREDIT = Pattern.compile(AMOUNT + " has been credited to your account " + ACCOUNT
            + ON_DATE + " by (.{1,500}?)" + REF);
    private static final Pattern BALANCE = Pattern.compile("available balance in your account " + ACCOUNT
            + " as on ([0-9]{2}/[0-9]{2}/[0-9]{4}) is " + AMOUNT);

    @Override
    public String bankId() {
        return BANK_ID;
    }

    @Override
    public String senderDomain() {
        return "asterdemobank.example";
    }

    @Override
    public BankAlert parse(String text) {
        Matcher m = EMI.matcher(text);
        if (m.find()) {
            return new BankAlert(BANK_ID, AlertKind.EMI_DEBIT, BankAlertFormat.date(m.group(4), DATE),
                    BankAlertFormat.amount(m.group(1)), "EMI DEBIT - LOAN XX" + m.group(2), BankAlertFormat.reference(m.group(5)),
                    m.group(3), Set.of());
        }
        m = DEBIT.matcher(text);
        if (m.find()) {
            return transaction(AlertKind.DEBIT, m);
        }
        m = CREDIT.matcher(text);
        if (m.find()) {
            return transaction(AlertKind.CREDIT, m);
        }
        m = BALANCE.matcher(text);
        if (m.find()) {
            return new BankAlert(BANK_ID, AlertKind.BALANCE, BankAlertFormat.date(m.group(2), DATE),
                    BankAlertFormat.amount(m.group(3)), "BALANCE ALERT", null, m.group(1), Set.of());
        }
        throw new AlertParseException("The alert text was not recognised.");
    }

    private static BankAlert transaction(AlertKind kind, Matcher m) {
        return new BankAlert(BANK_ID, kind, BankAlertFormat.date(m.group(3), DATE), BankAlertFormat.amount(m.group(1)),
                BankAlertFormat.description(m.group(4)), BankAlertFormat.reference(m.group(5)), m.group(2), Set.of());
    }
}
