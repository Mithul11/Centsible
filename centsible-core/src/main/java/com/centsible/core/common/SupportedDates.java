package com.centsible.core.common;

import java.time.LocalDate;

/**
 * The calendar range Centsible accepts for user-supplied dates (loan first due dates, goal target dates, planned
 * events, goal contributions): 1 Jan 1970 to 31 Dec 2100, both inclusive. Anything outside is a 400, so date
 * arithmetic on it (schedules, month counts) can never overflow into a {@link java.time.DateTimeException}.
 */
public final class SupportedDates {

    public static final LocalDate MIN = LocalDate.of(1970, 1, 1);
    public static final LocalDate MAX = LocalDate.of(2100, 12, 31);

    private SupportedDates() {
    }

    public static boolean isSupported(LocalDate date) {
        return date != null && !date.isBefore(MIN) && !date.isAfter(MAX);
    }

    /** @throws DomainValidationException when {@code date} is outside {@link #MIN}..{@link #MAX} */
    public static LocalDate require(LocalDate date, String field) {
        if (date != null && !isSupported(date)) {
            throw new DomainValidationException(field + " must be between " + MIN + " and " + MAX + ".");
        }
        return date;
    }
}
