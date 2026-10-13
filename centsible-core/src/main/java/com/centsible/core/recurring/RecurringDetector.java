package com.centsible.core.recurring;

import com.centsible.core.categorization.MerchantKeys;
import com.centsible.core.money.Money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Finds recurring expenses (subscriptions, rent, EMIs) in a user's expense history. Deterministic: the same input
 * always gives the same output, in the same order.
 *
 * <ol>
 *   <li><b>Key:</b> the merchant word from {@link MerchantKeys#of}; if there is none, the description upper-cased with
 *       digits removed and runs of other non-letters collapsed to one space. Expenses without a key are skipped.
 *       Expenses are grouped by (key, currency).</li>
 *   <li><b>Similar amount:</b> the group's median amount is taken (mean of the middle two for an even count, 4
 *       decimals HALF_EVEN). Expenses with {@code |amount - median| > max(1.00, 10% of median)} are dropped as one-offs.</li>
 *   <li><b>Monthly cadence:</b> at least {@link #MIN_OCCURRENCES} remaining expenses, and every gap between
 *       consecutive ones is {@link #MIN_GAP_DAYS} to {@link #MAX_GAP_DAYS} days inclusive (a month, give or take
 *       about five days of jitter, including 28-day Februaries).</li>
 *   <li><b>Still active:</b> the latest one is at most {@link #MAX_DAYS_SINCE_LAST} days before {@code today}.</li>
 *   <li><b>Next expected:</b> date = latest date plus one month; amount = the median of the kept expenses.</li>
 * </ol>
 */
public final class RecurringDetector {

    public static final int MIN_OCCURRENCES = 3;
    public static final int MIN_GAP_DAYS = 25;
    public static final int MAX_GAP_DAYS = 35;
    public static final int MAX_DAYS_SINCE_LAST = 45;
    public static final BigDecimal RELATIVE_AMOUNT_TOLERANCE = new BigDecimal("0.10");
    public static final BigDecimal MIN_AMOUNT_TOLERANCE = new BigDecimal("1.00");

    private RecurringDetector() {
    }

    public record Expense(UUID transactionId, LocalDate date, Money amount, String description, String category) {
    }

    public record RecurringExpense(String key, String category, int occurrences, LocalDate firstDate,
                                   LocalDate lastDate, Money lastAmount, Money typicalAmount,
                                   LocalDate nextExpectedDate, Money nextExpectedAmount, List<UUID> transactionIds) {
    }

    public static List<RecurringExpense> detect(List<Expense> expenses, LocalDate today) {
        Objects.requireNonNull(today, "today");
        Map<String, List<Expense>> groups = new TreeMap<>();
        for (Expense expense : expenses) {
            String key = key(expense.description());
            if (key != null && !expense.date().isAfter(today)) {
                groups.computeIfAbsent(key + "|" + expense.amount().currency().getCurrencyCode(), k -> new ArrayList<>())
                        .add(expense);
            }
        }
        List<RecurringExpense> found = new ArrayList<>();
        for (Map.Entry<String, List<Expense>> group : groups.entrySet()) {
            String key = group.getKey().substring(0, group.getKey().lastIndexOf('|'));
            evaluate(key, group.getValue(), today).ifPresent(found::add);
        }
        found.sort(Comparator.comparing(RecurringExpense::nextExpectedDate).thenComparing(RecurringExpense::key));
        return List.copyOf(found);
    }

    private static java.util.Optional<RecurringExpense> evaluate(String key, List<Expense> group, LocalDate today) {
        if (group.size() < MIN_OCCURRENCES) {
            return java.util.Optional.empty();
        }
        Money median = median(group.stream().map(Expense::amount).toList());
        List<Expense> kept = group.stream()
                .filter(e -> similar(median, e.amount()))
                .sorted(Comparator.comparing(Expense::date).thenComparing(Expense::transactionId))
                .toList();
        if (kept.size() < MIN_OCCURRENCES) {
            return java.util.Optional.empty();
        }
        for (int i = 1; i < kept.size(); i++) {
            long gap = ChronoUnit.DAYS.between(kept.get(i - 1).date(), kept.get(i).date());
            if (gap < MIN_GAP_DAYS || gap > MAX_GAP_DAYS) {
                return java.util.Optional.empty();
            }
        }
        Expense last = kept.get(kept.size() - 1);
        if (ChronoUnit.DAYS.between(last.date(), today) > MAX_DAYS_SINCE_LAST) {
            return java.util.Optional.empty();
        }
        Money typical = median(kept.stream().map(Expense::amount).toList());
        return java.util.Optional.of(new RecurringExpense(key, last.category(), kept.size(), kept.get(0).date(),
                last.date(), last.amount(), typical, last.date().plusMonths(1), typical,
                kept.stream().map(Expense::transactionId).toList()));
    }

    /** The grouping key, or null when the description has nothing usable. */
    public static String key(String description) {
        if (description == null) {
            return null;
        }
        String merchant = MerchantKeys.of(description);
        if (merchant != null) {
            return merchant;
        }
        String normalized = description.toUpperCase(Locale.ROOT)
                .replaceAll("\\p{N}", "")
                .replaceAll("[^\\p{L}]+", " ")
                .strip();
        return normalized.isEmpty() ? null : normalized;
    }

    static boolean similar(Money median, Money amount) {
        BigDecimal tolerance = median.toBigDecimal().abs().multiply(RELATIVE_AMOUNT_TOLERANCE)
                .setScale(Money.SCALE, RoundingMode.HALF_EVEN).max(MIN_AMOUNT_TOLERANCE);
        return amount.minus(median).abs().toBigDecimal().compareTo(tolerance) <= 0;
    }

    static Money median(List<Money> amounts) {
        List<Money> sorted = amounts.stream().sorted().toList();
        int n = sorted.size();
        if (n % 2 == 1) {
            return sorted.get(n / 2);
        }
        return sorted.get(n / 2 - 1).plus(sorted.get(n / 2)).dividedBy(2, Money.CALCULATION_ROUNDING);
    }
}
