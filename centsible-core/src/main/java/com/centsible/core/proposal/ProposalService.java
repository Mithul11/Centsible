package com.centsible.core.proposal;

import com.centsible.core.categorization.CategoryCorrectionService;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.money.Money;
import com.centsible.core.plan.PlanService;
import com.centsible.core.plan.PlanService.EventDetails;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Proposals: what agents suggest and the user decides.
 *
 * <ul>
 *   <li>{@link #propose} is the only thing an agent tool can do: it stores a PENDING proposal and changes nothing
 *       else.</li>
 *   <li>{@link #approve} and {@link #reject} are meant for an explicit action of the signed-in user. Approval applies
 *       the payload through the normal core services, in the same transaction as the status change, so either both
 *       happen or neither does. A decided proposal is final: deciding it again is a {@link ConflictException} (409)
 *       and applies nothing, so approval is applied at most once.</li>
 * </ul>
 *
 * Every method is scoped to the requesting user; another user's proposal is reported as not found.
 */
@Service
public class ProposalService {

    /** Caps how many undecided proposals an agent can pile up for one user. */
    public static final int MAX_PENDING_PER_USER = 50;
    public static final int MAX_LIST_SIZE = 100;

    private static final Pattern AGENT_NAME = Pattern.compile("[a-z0-9_-]{1,64}");

    private final ProposalRepository proposals;
    private final PlanService plans;
    private final CategoryCorrectionService corrections;
    private final Clock clock;

    public ProposalService(ProposalRepository proposals, PlanService plans, CategoryCorrectionService corrections,
                           Clock clock) {
        this.proposals = proposals;
        this.plans = plans;
        this.corrections = corrections;
        this.clock = clock;
    }

    /**
     * @param appliedRef what the approval created: the planned event or draft plan ID; null for category corrections
     *                   and undecided or rejected proposals
     */
    public record ProposalView(UUID id, ProposalKind kind, ProposalStatus status, ProposalPayload payload,
                               String createdByAgent, Instant createdAt, Instant decidedAt, UUID appliedRef,
                               long version) {
    }

    /** Stores a PENDING proposal. Changes no other data. */
    @Transactional
    public ProposalView propose(UUID userId, String agentName, ProposalPayload payload) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(payload, "payload");
        String agent = agentName == null ? "" : agentName.strip().toLowerCase(Locale.ROOT);
        if (!AGENT_NAME.matcher(agent).matches()) {
            throw new DomainValidationException("Agent name must match " + AGENT_NAME.pattern() + ".");
        }
        if (proposals.countByUserIdAndStatus(userId, ProposalStatus.PENDING) >= MAX_PENDING_PER_USER) {
            throw new DomainValidationException("There are already " + MAX_PENDING_PER_USER
                    + " proposals waiting for a decision; approve or reject some first.");
        }
        Proposal proposal = new Proposal(UUID.randomUUID(), userId, payload.proposalKind(),
                ProposalPayloads.toJson(payload), agent, now());
        return toView(proposals.saveAndFlush(proposal));
    }

    /** Newest first; {@code status} filters when not null. {@code limit} is 1 to {@link #MAX_LIST_SIZE}. */
    @Transactional(readOnly = true)
    public List<ProposalView> list(UUID userId, ProposalStatus status, int limit) {
        Objects.requireNonNull(userId, "userId");
        if (limit < 1 || limit > MAX_LIST_SIZE) {
            throw new DomainValidationException("limit must be between 1 and " + MAX_LIST_SIZE + ".");
        }
        PageRequest page = PageRequest.of(0, limit);
        List<Proposal> found = status == null
                ? proposals.findByUserIdOrderByCreatedAtDescIdAsc(userId, page)
                : proposals.findByUserIdAndStatusOrderByCreatedAtDescIdAsc(userId, status, page);
        return found.stream().map(ProposalService::toView).toList();
    }

    @Transactional(readOnly = true)
    public ProposalView get(UUID userId, UUID proposalId) {
        return toView(require(userId, proposalId));
    }

    /**
     * The user's approval: applies the payload, then marks the proposal APPROVED.
     *
     * @throws ConflictException when already decided, or when applying conflicts with newer data (for example a
     *                           transaction changed since the proposal); nothing is applied then
     */
    @Transactional
    public ProposalView approve(UUID userId, UUID proposalId) {
        Proposal proposal = requirePending(userId, proposalId);
        ProposalPayload payload = ProposalPayloads.fromJson(proposal.getKind(), proposal.getPayload());
        UUID appliedRef = apply(userId, payload);
        proposal.approve(now(), appliedRef);
        return toView(proposals.saveAndFlush(proposal));
    }

    /** The user's rejection. Applies nothing. */
    @Transactional
    public ProposalView reject(UUID userId, UUID proposalId) {
        Proposal proposal = requirePending(userId, proposalId);
        proposal.reject(now());
        return toView(proposals.saveAndFlush(proposal));
    }

    private UUID apply(UUID userId, ProposalPayload payload) {
        return switch (payload) {
            case PlannedEventProposal event -> plans.createEvent(userId, new EventDetails(event.title(), event.kind(),
                    Money.inr(event.amount()), event.date(), event.category(), event.note())).id();
            case MonthlyPlanProposal plan -> plans.createDraft(userId, plan.month(), plan.note(), plan.planLines()).id();
            case CategoryCorrectionsProposal categories -> {
                for (CategoryCorrectionsProposal.Item item : categories.items()) {
                    corrections.correct(userId, item.transactionId(), item.expectedVersion(), item.category(), true);
                }
                yield null;
            }
        };
    }

    private Proposal requirePending(UUID userId, UUID proposalId) {
        Proposal proposal = require(userId, proposalId);
        if (proposal.getStatus() != ProposalStatus.PENDING) {
            throw new ConflictException("The proposal was already "
                    + proposal.getStatus().name().toLowerCase(Locale.ROOT) + ".");
        }
        return proposal;
    }

    private Proposal require(UUID userId, UUID proposalId) {
        Objects.requireNonNull(userId, "userId");
        if (proposalId == null) {
            throw new NotFoundException("Proposal");
        }
        return proposals.findByIdAndUserId(proposalId, userId).orElseThrow(() -> new NotFoundException("Proposal"));
    }

    private static ProposalView toView(Proposal proposal) {
        return new ProposalView(proposal.getId(), proposal.getKind(), proposal.getStatus(),
                ProposalPayloads.fromJson(proposal.getKind(), proposal.getPayload()), proposal.getCreatedByAgent(),
                proposal.getCreatedAt(), proposal.getDecidedAt(), proposal.getAppliedRef(), proposal.getVersion());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
