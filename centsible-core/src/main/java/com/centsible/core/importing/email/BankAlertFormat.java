package com.centsible.core.importing.email;

import com.centsible.core.importing.AmountParser;
import com.centsible.core.ledger.DedupKeys;
import com.centsible.core.ledger.TransactionLabels;
import com.centsible.core.money.Money;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One bank's alert email format. Add a bank by adding an implementation (a Spring component), never by adding
 * branches. Implementations read the whitespace-collapsed body and must not echo any of it in error messages.
 */
public interface BankAlertFormat {

    Pattern WHITESPACE = Pattern.compile("\\s+");

    String bankId();

    /** The sender's email domain, e.g. {@code asterdemobank.example}. */
    String senderDomain();

    /**
     * @param text the subject and body, whitespace collapsed to single spaces
     * @throws AlertParseException when the text is not one of this bank's alerts
     */
    BankAlert parse(String text);

    default boolean supports(AlertEmail email) {
        String from = email.from().toLowerCase(Locale.ROOT).strip();
        int open = from.lastIndexOf('<');
        String address = open >= 0 && from.endsWith(">") ? from.substring(open + 1, from.length() - 1) : from;
        return address.endsWith("@" + senderDomain());
    }

    static Money amount(String value) {
        return AmountParser.parse(value).orElseThrow(() -> new AlertParseException("The amount is not valid."));
    }

    static LocalDate date(String value, DateTimeFormatter format) {
        try {
            return LocalDate.parse(value, format);
        } catch (DateTimeParseException e) {
            throw new AlertParseException("The date is not valid.");
        }
    }

    static String description(String value) {
        String stripped = value.strip();
        if (stripped.isEmpty() || stripped.length() > TransactionLabels.MAX_DESCRIPTION_LENGTH) {
            throw new AlertParseException("The description is missing or too long.");
        }
        return stripped;
    }

    static String reference(String value) {
        if (value.length() > DedupKeys.MAX_REFERENCE_LENGTH) {
            throw new AlertParseException("The reference is too long.");
        }
        return value;
    }

    /** The alert could not be read. The message never contains email text. */
    final class AlertParseException extends RuntimeException {
        public AlertParseException(String message) {
            super(message, null, false, false);
        }
    }
}
