package com.centsible.core.importing.email;

import com.centsible.core.importing.ImportLimits;
import com.centsible.core.importing.email.BankAlertFormat.AlertParseException;
import com.centsible.core.safety.InjectionDetector;
import com.centsible.core.safety.InjectionFlag;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Parses bank alert emails (debit, credit, EMI debit and balance alerts) with the registered
 * {@link BankAlertFormat}s. The email is untrusted: it is scanned for instruction-like text, the flags are kept on
 * the result, and nothing in it is ever acted on. Bodies are never logged and errors never quote them.
 */
@Component
public class BankAlertEmailParser {

    private final List<BankAlertFormat> formats;

    public BankAlertEmailParser(List<BankAlertFormat> formats) {
        this.formats = List.copyOf(formats);
    }

    /** Either an alert or a reason it could not be read. */
    public record Result(BankAlert alert, String error) {
        public boolean ok() {
            return alert != null;
        }
    }

    public Result parse(AlertEmail email) {
        if (email.body().length() > ImportLimits.MAX_EMAIL_BODY_CHARS) {
            return new Result(null, "The email body is too long.");
        }
        BankAlertFormat format = formats.stream().filter(f -> f.supports(email)).findFirst().orElse(null);
        if (format == null) {
            return new Result(null, "Not from a supported bank's alert address.");
        }
        String text = BankAlertFormat.WHITESPACE.matcher(email.subject() + " \n " + email.body()).replaceAll(" ").strip();
        try {
            BankAlert alert = format.parse(text);
            Set<InjectionFlag> flags = EnumSet.noneOf(InjectionFlag.class);
            flags.addAll(InjectionDetector.scan(email.subject()));
            flags.addAll(InjectionDetector.scan(email.body()));
            flags.addAll(InjectionDetector.scan(alert.description()));
            return new Result(new BankAlert(alert.bankId(), alert.kind(), alert.date(), alert.amount(),
                    alert.description(), alert.reference(), alert.accountLast4(), flags), null);
        } catch (AlertParseException e) {
            return new Result(null, e.getMessage());
        }
    }
}
