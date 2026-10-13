package com.centsible.core.recurring;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.TimeZones;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.recurring.RecurringDetector.Expense;
import com.centsible.core.recurring.RecurringDetector.RecurringExpense;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

/** Detects recurring expenses in the user's recent history (live expenses only). */
@Service
public class RecurringService {

    public static final int DEFAULT_LOOKBACK_DAYS = 180;
    public static final int MAX_LOOKBACK_DAYS = 730;

    private final LedgerReader ledger;
    private final Clock clock;

    public RecurringService(LedgerReader ledger, Clock clock) {
        this.ledger = ledger;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<RecurringExpense> detect(java.util.UUID userId, Integer lookbackDays) {
        int days = lookbackDays == null ? DEFAULT_LOOKBACK_DAYS : lookbackDays;
        if (days < 60 || days > MAX_LOOKBACK_DAYS) {
            throw new DomainValidationException("lookbackDays must be between 60 and " + MAX_LOOKBACK_DAYS + ".");
        }
        LocalDate today = TimeZones.todayInIndia(clock);
        List<Expense> expenses = ledger.liveExpenses(userId, today.minusDays(days), today).stream()
                .map(t -> new Expense(t.id(), t.date(), t.amount(), t.description(), t.category()))
                .toList();
        return RecurringDetector.detect(expenses, today);
    }
}
