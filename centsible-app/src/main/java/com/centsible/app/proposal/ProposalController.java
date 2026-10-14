package com.centsible.app.proposal;

import com.centsible.app.security.CurrentUser;
import com.centsible.app.security.SessionOnly;
import com.centsible.core.proposal.ProposalService;
import com.centsible.core.proposal.ProposalStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Proposals created by agents. Reading needs {@code plan:write}, the scope that already guards plans and planned
 * events (proposals are pending plan-level changes; a read-only {@code txn:read} token should not see pending write
 * intents). Approval and rejection are {@link SessionOnly}: only the signed-in user decides; a personal access
 * token, and therefore any agent or external client, never can.
 */
@RestController
@RequestMapping("/api/proposals")
@Validated
public class ProposalController {

    private final ProposalService proposals;

    public ProposalController(ProposalService proposals) {
        this.proposals = proposals;
    }

    /** Newest first. {@code status} filters (PENDING, APPROVED, REJECTED); {@code limit} 1 to 100, default 50. */
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public List<ProposalResponse> list(@RequestParam(required = false) ProposalStatus status,
                                       @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
                                       Authentication authentication) {
        return proposals.list(CurrentUser.id(authentication), status, limit).stream()
                .map(ProposalResponse::from)
                .toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public ProposalResponse get(@PathVariable UUID id, Authentication authentication) {
        return ProposalResponse.from(proposals.get(CurrentUser.id(authentication), id));
    }

    /** Applies the proposal through the normal services. Deciding twice is 409. Interactive sessions only. */
    @PostMapping("/{id}/approval")
    @SessionOnly
    public ProposalResponse approve(@PathVariable UUID id, Authentication authentication) {
        return ProposalResponse.from(proposals.approve(CurrentUser.id(authentication), id));
    }

    /** Rejects the proposal; nothing is applied. Deciding twice is 409. Interactive sessions only. */
    @PostMapping("/{id}/rejection")
    @SessionOnly
    public ProposalResponse reject(@PathVariable UUID id, Authentication authentication) {
        return ProposalResponse.from(proposals.reject(CurrentUser.id(authentication), id));
    }
}
