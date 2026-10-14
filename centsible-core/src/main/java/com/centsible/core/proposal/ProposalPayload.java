package com.centsible.core.proposal;

/**
 * The typed content of a proposal. Every implementation validates itself in its canonical constructor, which
 * runs both when a tool builds it and when it is read back from JSON, so a stored payload is always valid.
 */
public sealed interface ProposalPayload
        permits PlannedEventProposal, CategoryCorrectionsProposal, MonthlyPlanProposal {

    ProposalKind proposalKind();
}
