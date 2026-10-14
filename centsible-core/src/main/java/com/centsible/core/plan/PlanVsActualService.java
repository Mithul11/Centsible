package com.centsible.core.plan;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.common.TimeZones;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.plan.PlanService.PlanView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Plan versus actual for one month. The plan compared is the month's approved plan or, when none is approved, its
 * most recently created draft. Actual spending runs up to today for the current month. Scoped to the user.
 */
@Service
public class PlanVsActualService {

    private final PlanService plans;
    private final LedgerReader ledger;
    private final Clock clock;

    public PlanVsActualService(PlanService plans, LedgerReader ledger, Clock clock) {
        this.plans = plans;
        this.ledger = ledger;
        this.clock = clock;
    }

    /** @throws NotFoundException when the user has no plan for the month */
    @Transactional(readOnly = true)
    public PlanVsActual.Result compare(UUID userId, YearMonth month) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(month, "month");
        LocalDate today = TimeZones.todayInIndia(clock);
        if (month.isAfter(YearMonth.from(today))) {
            throw new DomainValidationException("Plan versus actual is only available for months that have started.");
        }
        List<PlanView> candidates = plans.listPlans(userId, month);
        PlanView plan = candidates.stream()
                .filter(view -> view.status() == MonthlyPlan.Status.APPROVED)
                .findFirst()
                .orElseGet(() -> candidates.stream()
                        .max(Comparator.comparing(PlanView::createdAt).thenComparing(PlanView::id))
                        .orElseThrow(() -> new NotFoundException("Plan")));
        LocalDate to = month.atEndOfMonth().isAfter(today) ? today : month.atEndOfMonth();
        return PlanVsActual.compare(plan.id(), month, plan.status(), plan.lines(),
                ledger.liveExpenses(userId, month.atDay(1), to), plan.currency());
    }
}
