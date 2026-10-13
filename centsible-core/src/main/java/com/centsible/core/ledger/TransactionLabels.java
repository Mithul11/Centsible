package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/** Normalisation and rules for the non-monetary details of a transaction: category, tags, splits, text. */
public final class TransactionLabels {

    public static final int MAX_CATEGORY_LENGTH = 64;
    public static final int MAX_TAG_LENGTH = 50;
    public static final int MAX_TAGS = 20;
    public static final int MAX_SPLITS = 50;
    public static final int MAX_DESCRIPTION_LENGTH = 500;
    public static final int MAX_NOTE_LENGTH = 200;

    private TransactionLabels() {
    }

    /** Trimmed; blank means "uncategorised" (null). */
    public static String category(String category) {
        String trimmed = trimToNull(category);
        if (trimmed != null && trimmed.length() > MAX_CATEGORY_LENGTH) {
            throw new DomainValidationException("Category must be at most " + MAX_CATEGORY_LENGTH + " characters.");
        }
        return trimmed;
    }

    public static String description(String description) {
        String trimmed = trimToNull(description);
        if (trimmed != null && trimmed.length() > MAX_DESCRIPTION_LENGTH) {
            throw new DomainValidationException(
                    "Description must be at most " + MAX_DESCRIPTION_LENGTH + " characters.");
        }
        return trimmed;
    }

    /** Trimmed, lower-cased, de-duplicated and sorted. */
    public static List<String> tags(Collection<String> tags) {
        if (tags == null) {
            return List.of();
        }
        TreeSet<String> normalized = new TreeSet<>();
        for (String tag : tags) {
            String trimmed = trimToNull(tag);
            if (trimmed == null) {
                throw new DomainValidationException("Tags must not be blank.");
            }
            if (trimmed.length() > MAX_TAG_LENGTH) {
                throw new DomainValidationException("Tags must be at most " + MAX_TAG_LENGTH + " characters.");
            }
            normalized.add(trimmed.toLowerCase(Locale.ROOT));
        }
        if (normalized.size() > MAX_TAGS) {
            throw new DomainValidationException("At most " + MAX_TAGS + " tags are allowed.");
        }
        return List.copyOf(normalized);
    }

    /**
     * Validates and normalises splits. An empty list means "not split". Otherwise every split is positive,
     * in the parent's currency, and the splits sum to exactly the parent amount (compared by value, so
     * 10.0 and 10.00 are the same).
     */
    public static List<SplitLine> splits(TransactionKind kind, Money parentAmount, List<SplitLine> splits) {
        if (splits == null || splits.isEmpty()) {
            return List.of();
        }
        if (!kind.allowsSplits()) {
            throw new DomainValidationException("Only expenses and income can be split.");
        }
        if (splits.size() > MAX_SPLITS) {
            throw new DomainValidationException("At most " + MAX_SPLITS + " splits are allowed.");
        }
        List<SplitLine> normalized = new ArrayList<>(splits.size());
        // Summed as raw BigDecimal: 50 splits of up to 10^15 each can exceed what Money holds, and the
        // comparison with the parent must still give a validation error, not an overflow.
        BigDecimal total = BigDecimal.ZERO;
        for (SplitLine split : splits) {
            if (!split.amount().currency().equals(parentAmount.currency())) {
                throw new DomainValidationException("Splits must be in the transaction's currency.");
            }
            if (!split.amount().isPositive()) {
                throw new DomainValidationException("Each split amount must be positive.");
            }
            String note = trimToNull(split.note());
            if (note != null && note.length() > MAX_NOTE_LENGTH) {
                throw new DomainValidationException("Split notes must be at most " + MAX_NOTE_LENGTH + " characters.");
            }
            total = total.add(split.amount().toBigDecimal());
            normalized.add(new SplitLine(split.amount(), category(split.category()), note));
        }
        if (total.compareTo(parentAmount.toBigDecimal()) != 0) {
            String shown = Money.fits(total) ? Money.of(total, parentAmount.currency()).toPlainString()
                    : total.toPlainString();
            throw new DomainValidationException("Splits sum to " + shown
                    + " but the transaction amount is " + parentAmount.toPlainString() + ".");
        }
        return List.copyOf(normalized);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
