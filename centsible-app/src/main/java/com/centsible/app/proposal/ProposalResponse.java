package com.centsible.app.proposal;

import com.centsible.core.proposal.ProposalKind;
import com.centsible.core.proposal.ProposalPayload;
import com.centsible.core.proposal.ProposalService.ProposalView;
import com.centsible.core.proposal.ProposalStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * A proposal as shown to its owner. {@code payload} is the typed record for {@code kind}, with amounts as strings.
 *
 * @param appliedRef what approval created (planned event or draft plan ID); null otherwise
 */
public record ProposalResponse(UUID id, ProposalKind kind, ProposalStatus status, ProposalPayload payload,
                               String createdByAgent, Instant createdAt, Instant decidedAt, UUID appliedRef,
                               long version) {

    static ProposalResponse from(ProposalView view) {
        return new ProposalResponse(view.id(), view.kind(), view.status(), view.payload(), view.createdByAgent(),
                view.createdAt(), view.decidedAt(), view.appliedRef(), view.version());
    }
}
