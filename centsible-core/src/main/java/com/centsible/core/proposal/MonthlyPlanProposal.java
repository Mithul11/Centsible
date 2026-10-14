package com.centsible.core.proposal;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.SupportedDates;
import com.centsible.core.ledger.TransactionLabels;
import com.centsible.core.money.Money;
import com.centsible.core.plan.PlanLine;
import com.centsible.core.plan.PlanService;

import java.time.YearMonth;
import java.util.List;
import java.util.Objects;

/**
 * Create a DRAFT monthly plan with these lines (INR). Approving the proposal never approves the plan: that stays a
 * separate, explicit user action on the plan.
 */
public record MonthlyPlanProposal(YearMonth month, String note, List<Line> lines) implements ProposalPayload {

    public static final int MAX_LINES = PlanService.MAX_PLAN_LINES;

    /** @param amount INR, plain decimal string */
    public record Line(PlanLine.Kind kind, String category, String amount) {
        public Line {
            if (kind == null) {
                throw new DomainValidationException("Each plan line needs a kind: INCOME, EXPENSE or SAVING.");
            }
            category = TransactionLabels.category(category);
            if (category == null) {
                throw new DomainValidationException("Each plan line needs a category.");
            }
            amount = ProposalAmounts.require(amount, "Plan amount");
        }

        public PlanLine toPlanLine() {
            return new PlanLine(kind, category, Money.inr(amount));
        }
    }

    public MonthlyPlanProposal {
        if (month == null) {
            throw new DomainValidationException("Month is required.");
        }
        SupportedDates.require(month.atDay(1), "Month");
        note = note == null || note.isBlank() ? null : note.strip();
        if (note != null && note.length() > PlanService.MAX_PLAN_NOTE_LENGTH) {
            throw new DomainValidationException("Note must be at most " + PlanService.MAX_PLAN_NOTE_LENGTH
                    + " characters.");
        }
        if (lines == null || lines.isEmpty() || lines.size() > MAX_LINES) {
            throw new DomainValidationException("A plan proposal has 1 to " + MAX_LINES + " lines.");
        }
        if (lines.stream().anyMatch(Objects::isNull)) {
            throw new DomainValidationException("Plan lines must not be null.");
        }
        lines = List.copyOf(lines);
    }

    public List<PlanLine> planLines() {
        return lines.stream().map(Line::toPlanLine).toList();
    }

    /** Totals computed in Java: {@code net = income - expense - saving}. */
    public PlanLine.Totals totals() {
        return PlanLine.Totals.of(planLines(), Money.INR);
    }

    @Override
    public ProposalKind proposalKind() {
        return ProposalKind.MONTHLY_PLAN;
    }
}
