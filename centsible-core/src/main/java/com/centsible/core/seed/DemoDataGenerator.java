package com.centsible.core.seed;

import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.money.Money;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Generates six months of fabricated activity for one demo user: salary, rent, one loan EMI, subscriptions,
 * everyday UPI spends and a few unusual purchases. Every name, handle and reference is invented ("DEMO" appears in
 * every merchant string and every UPI handle ends in {@code @okdemo}).
 *
 * <p>Deterministic: the same seed and end month always give exactly the same rows ({@link Random} with a fixed
 * seed is specified to produce the same sequence on every JVM, and rows are generated in a fixed order).
 */
public final class DemoDataGenerator {

    public static final long DEFAULT_SEED = 20_260_401L;
    public static final YearMonth DEFAULT_END_MONTH = YearMonth.of(2026, 9);
    public static final int MONTHS = 6;

    public static final String ACCOUNT_KEY = "savings";
    public static final String ACCOUNT_NAME = "Aster Demo Savings";
    public static final Money OPENING_BALANCE = Money.inr("60000.00");

    private static final String[] FOOD = {"SWIGGY", "ZOMATO", "DEMO DOSA CORNER", "DEMO CHAI POINT"};
    private static final String[] RIDES = {"UBER DEMO", "OLA DEMO", "AUTO RIDE DEMO", "RAPIDO DEMO"};
    private static final String[] GROCERY = {"BIGBASKET DEMO", "DMART DEMO", "DEMO KIRANA STORE"};

    private DemoDataGenerator() {
    }

    /** One demo transaction. {@code reference} is unique within the dataset and drives dedup and idempotency. */
    public record DemoTransaction(LocalDate date, Money amount, TransactionDirection direction, String description,
                                  String reference, String category) {
    }

    public record DemoDataset(String accountKey, String accountName, Money openingBalance, LocalDate openingDate,
                              List<DemoTransaction> transactions) {
    }

    public static DemoDataset generate() {
        return generate(DEFAULT_SEED, DEFAULT_END_MONTH);
    }

    public static DemoDataset generate(long seed, YearMonth endMonth) {
        Random random = new Random(seed);
        YearMonth first = endMonth.minusMonths(MONTHS - 1L);
        List<DemoTransaction> rows = new ArrayList<>();
        int[] sequence = {0};
        for (int i = 0; i < MONTHS; i++) {
            YearMonth month = first.plusMonths(i);
            Builder add = new Builder(rows, sequence);
            fixedItems(add, month, random);
            everydaySpends(add, month, random);
            unusualSpend(add, month, i);
        }
        rows.sort(Comparator.comparing(DemoTransaction::date).thenComparing(DemoTransaction::reference));
        return new DemoDataset(ACCOUNT_KEY, ACCOUNT_NAME, OPENING_BALANCE, first.atDay(1).minusDays(1), List.copyOf(rows));
    }

    private static void fixedItems(Builder add, YearMonth month, Random random) {
        String label = month.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH).toUpperCase(Locale.ROOT)
                + " " + month.getYear();
        add.credit(month.atDay(1), "85000.00", "NEFT CR-ACME DEMO SOFTWARE PVT LTD-SALARY " + label, "Salary");
        add.debit(month.atDay(5), "22000.00", "UPI/RENT " + label + "/landlord.demo@okdemo", "Rent");
        add.debit(month.atDay(10), "12450.00", "ACH DR-NORTHWIND DEMO FINANCE-LOAN EMI", "Loan EMI");
        add.debit(month.atDay(12), "649.00", "NETFLIX DEMO SUBSCRIPTION", "Subscriptions");
        add.debit(month.atDay(15), "119.00", "SPOTIFY DEMO PREMIUM", "Subscriptions");
        add.debit(month.atDay(20), "299.00", "UPI/DEMO MOBILE RECHARGE/recharge.demo@okdemo", "Subscriptions");
        add.debit(month.atDay(18), rupees(random, 1400, 2600), "BBPS DEMO ELECTRICITY BOARD BILL", "Utilities");
    }

    private static void everydaySpends(Builder add, YearMonth month, Random random) {
        for (int day = 1; day <= month.lengthOfMonth(); day++) {
            LocalDate date = month.atDay(day);
            if (random.nextInt(100) < 45) {
                String merchant = FOOD[random.nextInt(FOOD.length)];
                add.debit(date, rupees(random, 150, 750), upi(merchant), "Food");
            }
            if (random.nextInt(100) < 35) {
                String merchant = RIDES[random.nextInt(RIDES.length)];
                add.debit(date, rupees(random, 60, 420), upi(merchant), "Transport");
            }
            if (date.getDayOfWeek() == DayOfWeek.SATURDAY) {
                String merchant = GROCERY[random.nextInt(GROCERY.length)];
                add.debit(date, paise(random, 80_000, 320_000), "POS " + merchant + " BENGALURU", "Groceries");
            }
            if (day == 8 || day == 22) {
                add.debit(date, rupees(random, 1800, 3000), "POS DEMO FUEL STATION HSR LAYOUT", "Fuel");
            }
        }
    }

    /** One out-of-pattern purchase in some months, for the insights agent to notice. */
    private static void unusualSpend(Builder add, YearMonth month, int index) {
        switch (index) {
            case 1 -> add.debit(month.atDay(14), "7850.00", "POS APOLLO DEMO PHARMACY", "Health");
            case 3 -> add.debit(month.atDay(17), "54999.00", "POS CROMA DEMO ELECTRONICS LAPTOP", "Shopping");
            case 4 -> add.debit(month.atDay(9), "18400.00", "MAKEMYTRIP DEMO FLIGHT BLR-DEL", "Travel");
            case 5 -> add.credit(month.atDay(25), "15000.00", "NEFT CR-ACME DEMO SOFTWARE PVT LTD-BONUS", "Salary");
            default -> {
            }
        }
    }

    private static String upi(String merchant) {
        String handle = merchant.toLowerCase(Locale.ROOT).replace(' ', '.') + "@okdemo";
        return "UPI/" + merchant + "/" + handle;
    }

    private static String rupees(Random random, int min, int max) {
        return (min + random.nextInt(max - min + 1)) + ".00";
    }

    private static String paise(Random random, int min, int max) {
        return Money.ofMinor(min + random.nextInt(max - min + 1), Money.INR).toPlainString();
    }

    private record Builder(List<DemoTransaction> rows, int[] sequence) {
        void debit(LocalDate date, String amount, String description, String category) {
            add(date, amount, TransactionDirection.DEBIT, description, category);
        }

        void credit(LocalDate date, String amount, String description, String category) {
            add(date, amount, TransactionDirection.CREDIT, description, category);
        }

        private void add(LocalDate date, String amount, TransactionDirection direction, String description,
                         String category) {
            String reference = "SEED" + date.toString().replace("-", "") + String.format(Locale.ROOT, "%04d", ++sequence[0]);
            rows.add(new DemoTransaction(date, Money.inr(amount), direction, description, reference, category));
        }
    }
}
