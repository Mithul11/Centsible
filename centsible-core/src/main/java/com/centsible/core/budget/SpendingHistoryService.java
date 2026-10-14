package com.centsible.core.budget;

import com.centsible.core.budget.SpendingHistory.MonthSpending;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.TimeZones;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.money.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Monthly spending history (INR) over a bounded window of months. Scoped to the requesting user. */
@Service
public class SpendingHistoryService {

    public static final int MAX_MONTHS = 12;

    private final LedgerReader ledger;
    private final Clock clock;

    public SpendingHistoryService(LedgerReader ledger, Clock clock) {
        this.ledger = ledger;
        this.clock = clock;
    }

    /**
     * The {@code months} months ending with {@code lastMonth} (the current India month when null), oldest first.
     * A month that has not ended counts expenses up to today only.
     */
    @Transactional(readOnly = true)
    public List<MonthSpending> monthly(UUID userId, YearMonth lastMonth, int months) {
        Objects.requireNonNull(userId, "userId");
        if (months < 1 || months > MAX_MONTHS) {
            throw new DomainValidationException("months must be between 1 and " + MAX_MONTHS + ".");
        }
        LocalDate today = TimeZones.todayInIndia(clock);
        YearMonth last = lastMonth == null ? YearMonth.from(today) : lastMonth;
        if (last.isAfter(YearMonth.from(today))) {
            throw new DomainValidationException("The last month must not be in the future.");
        }
        YearMonth first = last.minusMonths(months - 1L);
        LocalDate to = last.atEndOfMonth().isAfter(today) ? today : last.atEndOfMonth();
        return SpendingHistory.of(ledger.liveExpenses(userId, first.atDay(1), to), first, last, Money.INR);
    }

}
