package com.centsible.core.proposal;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.SupportedDates;
import com.centsible.core.ledger.TransactionLabels;
import com.centsible.core.plan.PlanService;
import com.centsible.core.plan.PlannedEvent;

import java.time.LocalDate;

/**
 * Create one planned event. Same limits as {@link PlanService#createEvent}.
 *
 * @param amount INR, plain decimal string
 */
public record PlannedEventProposal(String title, PlannedEvent.Kind kind, String amount, LocalDate date,
                                   String category, String note) implements ProposalPayload {

    public PlannedEventProposal {
        title = title == null ? "" : title.strip();
        if (title.isEmpty() || title.length() > PlanService.MAX_TITLE_LENGTH) {
            throw new DomainValidationException("Title must be 1 to " + PlanService.MAX_TITLE_LENGTH + " characters.");
        }
        if (kind == null) {
            throw new DomainValidationException("Kind must be EXPENSE or INCOME.");
        }
        amount = ProposalAmounts.require(amount, "Amount");
        if (date == null) {
            throw new DomainValidationException("Date is required.");
        }
        SupportedDates.require(date, "Date");
        category = TransactionLabels.category(category);
        note = note == null || note.isBlank() ? null : note.strip();
        if (note != null && note.length() > PlanService.MAX_NOTE_LENGTH) {
            throw new DomainValidationException("Note must be at most " + PlanService.MAX_NOTE_LENGTH + " characters.");
        }
    }

    @Override
    public ProposalKind proposalKind() {
        return ProposalKind.PLANNED_EVENT;
    }
}
