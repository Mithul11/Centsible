package com.centsible.core.importing;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns short chat-style phrases into a transaction with plain rules (no LLM, no guessing).
 *
 * <pre>
 * entry       := [date] verb [what] amount [unit] [connector] [what] [date]
 * verb        := spent | spend | paid | pay | bought | got | received | earned      (first three groups: debit)
 * amount      := [₹ | rs | rs. | inr] digits with optional 1,00,000 or 100,000 grouping and up to 2 decimals
 * unit        := rs | rs. | rupees | inr | /-
 * connector   := on | for | at | to | from | towards | as | in
 * date        := today | yesterday | day before yesterday | on yyyy-mm-dd | on dd/mm/yyyy
 * </pre>
 *
 * Other date words (tomorrow, weekday names, "last week", "next month", "... ago") are refused rather than guessed.
 *
 * Examples: "spent 60 on auto", "paid 1,200 for groceries yesterday", "got salary 85000",
 * "received ₹500 from rahul on 03/03/2026". Anything else is rejected with an {@link UnparseableEntryException}
 * explaining what is missing. The description is untrusted user text and is stored as data only.
 */
public final class ChatEntryParser {

    public static final int MAX_DESCRIPTION_LENGTH = 100;

    private static final Pattern TRAILING_DATE = Pattern.compile(
            "\\s+(?:(?<rel>today|yesterday|day before yesterday)|on\\s+(?<abs>\\d{4}-\\d{2}-\\d{2}|\\d{1,2}/\\d{1,2}/\\d{4}))$");
    private static final Pattern LEADING_DATE = Pattern.compile(
            "^(?<rel>today|yesterday|day before yesterday),?\\s+");

    /**
     * Date words the grammar does not support. They are refused instead of being folded into the description and
     * the entry silently dated today.
     */
    private static final String WEEKDAY = "monday|tuesday|wednesday|thursday|friday|saturday|sunday";
    private static final Pattern UNSUPPORTED_DATE = Pattern.compile(
            "\\b(?:tomorrow|tmrw|tonight|day after|(?:" + WEEKDAY + ")s?"
                    + "|(?:last|next|this|coming|previous)\\s+(?:week|weekend|month|year|night|morning|afternoon|evening|day)"
                    + "|\\w+\\s+ago)\\b");

    private static final Pattern ENTRY = Pattern.compile(
            "^(?<verb>spent|spend|paid|pay|bought|got|received|earned)"
                    + "(?:\\s+(?<pre>\\p{L}[\\p{L}\\s'&.-]*?))??"
                    + "\\s+(?<amount>(?:₹\\s?|rs\\.?\\s?|inr\\s?)?\\d[\\d,]*(?:\\.\\d+)?)"
                    + "(?:\\s*(?:rupees|rs\\.?|inr|/-)(?=\\s|$))?"
                    + "(?:\\s+(?<connector>on|for|at|to|from|towards|as|in)(?=\\s|$))?"
                    + "(?:\\s+(?<post>.+))?$");

    /** A second amount with a currency marker in the description means two transactions in one phrase. */
    private static final Pattern SECOND_AMOUNT = Pattern.compile("(?:₹|\\brs\\.?|\\binr)\\s?\\d");

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("d/M/uuuu")
            .withResolverStyle(ResolverStyle.STRICT);

    private ChatEntryParser() {
    }

    /** The parsed entry. {@code date} defaults to {@code today} (the user's date in India). */
    public record ChatEntry(TransactionDirection direction, Money amount, String description, LocalDate date) {
    }

    public static ChatEntry parse(String text, LocalDate today) {
        Objects.requireNonNull(today, "today");
        if (text == null || text.isBlank()) {
            throw new UnparseableEntryException("Type something like \"spent 60 on auto\".");
        }
        if (text.length() > ImportLimits.MAX_CHAT_LENGTH) {
            throw new UnparseableEntryException("Keep the entry under " + ImportLimits.MAX_CHAT_LENGTH
                    + " characters, one transaction at a time.");
        }
        String input = text.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        input = input.replaceAll("[.!]+$", "");

        LocalDate date = null;
        Matcher leading = LEADING_DATE.matcher(input);
        if (leading.find()) {
            date = relative(leading.group("rel"), today);
            input = input.substring(leading.end());
        }
        Matcher trailing = TRAILING_DATE.matcher(input);
        if (trailing.find()) {
            if (date != null) {
                throw new UnparseableEntryException("Give the date only once.");
            }
            date = trailing.group("rel") != null ? relative(trailing.group("rel"), today)
                    : absolute(trailing.group("abs"));
            input = input.substring(0, trailing.start());
        }
        if (UNSUPPORTED_DATE.matcher(input).find()) {
            throw new UnparseableEntryException("Only today, yesterday, day before yesterday or an exact date "
                    + "(on yyyy-mm-dd or on dd/mm/yyyy) can be used as the date.");
        }
        if (date == null) {
            date = today;
        }
        if (date.isAfter(today)) {
            throw new UnparseableEntryException("The date is in the future.");
        }

        Matcher entry = ENTRY.matcher(input);
        if (!entry.matches()) {
            throw new UnparseableEntryException(hint(input));
        }
        Money amount = AmountParser.parse(entry.group("amount").replace(" ", ""))
                .orElseThrow(() -> new UnparseableEntryException(
                        "Could not read the amount. Use digits like 60, 1,200 or 1,00,000.50."));
        String description = description(entry.group("pre"), entry.group("connector"), entry.group("post"));
        TransactionDirection direction = switch (entry.group("verb")) {
            case "got", "received", "earned" -> TransactionDirection.CREDIT;
            default -> TransactionDirection.DEBIT;
        };
        return new ChatEntry(direction, amount, description, date);
    }

    private static String description(String pre, String connector, String post) {
        String before = pre == null ? "" : pre.strip();
        String after = post == null ? "" : post.strip();
        String description;
        if (!before.isEmpty() && !after.isEmpty()) {
            description = before + " " + (connector == null ? "" : connector + " ") + after;
        } else {
            description = before.isEmpty() ? after : before;
        }
        if (description.isEmpty()) {
            throw new UnparseableEntryException("Say what it was for, e.g. \"spent 60 on auto\".");
        }
        if (SECOND_AMOUNT.matcher(description).find()) {
            throw new UnparseableEntryException("Enter one transaction at a time.");
        }
        if (description.chars().anyMatch(Character::isDigit)) {
            throw new UnparseableEntryException(
                    "The phrase has more than one number, so the amount is unclear. Try \"spent 40 on samosas\".");
        }
        if (description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new UnparseableEntryException("Keep the description under " + MAX_DESCRIPTION_LENGTH
                    + " characters.");
        }
        return description;
    }

    private static String hint(String input) {
        if (!input.matches("^(spent|spend|paid|pay|bought|got|received|earned)\\b.*")) {
            return "Start with what happened: spent, paid, bought, got or received.";
        }
        if (!input.matches(".*\\d.*")) {
            return "Include the amount, e.g. \"spent 60 on auto\".";
        }
        return "Could not understand that. Try \"spent 60 on auto\" or \"got salary 85000\".";
    }

    private static LocalDate relative(String word, LocalDate today) {
        return switch (word) {
            case "today" -> today;
            case "yesterday" -> today.minusDays(1);
            default -> today.minusDays(2);
        };
    }

    private static LocalDate absolute(String text) {
        try {
            return text.contains("-") ? LocalDate.parse(text) : LocalDate.parse(text, DMY);
        } catch (DateTimeParseException e) {
            throw new UnparseableEntryException("The date is not valid. Use yyyy-mm-dd or dd/mm/yyyy.");
        }
    }

    /** The phrase could not be understood. Maps to HTTP 400; the message says what to change. */
    public static final class UnparseableEntryException extends DomainValidationException {
        public UnparseableEntryException(String message) {
            super(message);
        }
    }
}
