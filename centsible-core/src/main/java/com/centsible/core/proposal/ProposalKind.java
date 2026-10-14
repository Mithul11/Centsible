package com.centsible.core.proposal;

/** What a proposal would do once the user approves it. Each kind has exactly one typed payload record. */
public enum ProposalKind {
    /** Create one planned event ({@link PlannedEventProposal}). */
    PLANNED_EVENT(PlannedEventProposal.class),
    /** Re-categorise transactions and learn a rule per merchant ({@link CategoryCorrectionsProposal}). */
    CATEGORY_CORRECTIONS(CategoryCorrectionsProposal.class),
    /** Create a DRAFT monthly plan ({@link MonthlyPlanProposal}); approving the plan itself is a separate step. */
    MONTHLY_PLAN(MonthlyPlanProposal.class);

    private final Class<? extends ProposalPayload> payloadType;

    ProposalKind(Class<? extends ProposalPayload> payloadType) {
        this.payloadType = payloadType;
    }

    public Class<? extends ProposalPayload> payloadType() {
        return payloadType;
    }
}
