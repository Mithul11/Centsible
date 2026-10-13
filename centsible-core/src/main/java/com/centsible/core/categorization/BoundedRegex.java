package com.centsible.core.categorization;

import com.centsible.core.common.DomainValidationException;

import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * User-supplied regular expressions, guarded against catastrophic backtracking: the matcher reads the input
 * through a {@link CharSequence} that gives up when its {@link Budget} runs out, and a pattern that gives up is
 * treated as "no match".
 *
 * <p>The budget is two-level. Each row (one description) gets {@link #MAX_CHAR_READS} reads <em>shared by all of
 * the user's regex rules</em>, and the whole request (a preview or confirm of up to 5,000 rows) gets
 * {@link #MAX_REQUEST_CHAR_READS}. Once the request budget is spent, regex rules simply stop matching for the
 * remaining rows; non-regex rules still apply and the import itself never fails because of it.
 */
final class BoundedRegex {

    static final int MAX_PATTERN_LENGTH = 200;
    /**
     * Character reads allowed per row, across all regex rules together. Ordinary patterns on a 500-character
     * description use a few thousand at most.
     */
    static final int MAX_CHAR_READS = 200_000;
    /**
     * Character reads allowed per request across all rows and rules: room for 25 ordinary (linear-time) regex rules
     * on 5,000 typical descriptions, while capping the worst case at about a second of
     * CPU instead of the previous 500 rules x 5,000 rows x 200,000 reads.
     */
    static final long MAX_REQUEST_CHAR_READS = 100_000_000L;

    private BoundedRegex() {
    }

    static Pattern compile(String regex) {
        if (regex.length() > MAX_PATTERN_LENGTH) {
            throw new DomainValidationException("Patterns must be at most " + MAX_PATTERN_LENGTH + " characters.");
        }
        try {
            return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        } catch (PatternSyntaxException e) {
            throw new DomainValidationException("The pattern is not a valid regular expression.");
        }
    }

    /** One match attempt with a fresh single-row budget. */
    static boolean find(Pattern pattern, String input) {
        Budget budget = new Budget(MAX_REQUEST_CHAR_READS, MAX_CHAR_READS);
        budget.startRow();
        return find(pattern, input, budget);
    }

    /** One match attempt charged to {@code budget}'s current row (and request). False when the budget runs out. */
    static boolean find(Pattern pattern, String input, Budget budget) {
        if (!budget.rowHasReads()) {
            return false;
        }
        try {
            return pattern.matcher(new BudgetedCharSequence(input, budget)).find();
        } catch (BudgetExceeded e) {
            return false;
        }
    }

    /**
     * Read budget for one request. Not thread-safe: a request categorises its rows on one thread. Call
     * {@link #startRow()} before matching each row.
     */
    static final class Budget {

        private final int perRow;
        private long requestRemaining;
        private long rowRemaining;

        Budget(long perRequest, int perRow) {
            if (perRequest < 0 || perRow < 0) {
                throw new IllegalArgumentException("Budgets must not be negative.");
            }
            this.requestRemaining = perRequest;
            this.perRow = perRow;
        }

        static Budget forRequest() {
            return new Budget(MAX_REQUEST_CHAR_READS, MAX_CHAR_READS);
        }

        /** Gives the next row its allowance: the per-row cap, or whatever is left of the request if less. */
        void startRow() {
            rowRemaining = Math.min(perRow, requestRemaining);
        }

        /** True once the whole request's reads are spent; regex rules are then skipped. */
        boolean requestExhausted() {
            return requestRemaining <= 0;
        }

        boolean rowHasReads() {
            return rowRemaining > 0;
        }

        long requestRemaining() {
            return requestRemaining;
        }

        long rowRemaining() {
            return rowRemaining;
        }

        private void charge() {
            if (rowRemaining <= 0 || requestRemaining <= 0) {
                throw new BudgetExceeded();
            }
            rowRemaining--;
            requestRemaining--;
        }
    }

    private static final class BudgetExceeded extends RuntimeException {
        BudgetExceeded() {
            super(null, null, false, false);
        }
    }

    private record BudgetedCharSequence(CharSequence delegate, Budget budget) implements CharSequence {
        @Override
        public int length() {
            return delegate.length();
        }

        @Override
        public char charAt(int index) {
            budget.charge();
            return delegate.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new BudgetedCharSequence(delegate.subSequence(start, end), budget);
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }
}
