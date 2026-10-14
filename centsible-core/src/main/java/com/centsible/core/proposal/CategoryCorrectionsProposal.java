package com.centsible.core.proposal;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.ledger.TransactionLabels;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Set the category of up to {@link #MAX_ITEMS} transactions. Approval applies each one as a user correction (which
 * also creates or updates the merchant rule). {@code expectedVersion} is the transaction version the agent saw: if
 * the transaction changed since, approval is refused (409) rather than overwriting the newer change.
 */
public record CategoryCorrectionsProposal(List<Item> items) implements ProposalPayload {

    public static final int MAX_ITEMS = 50;

    /** @param previousCategory the category when proposed (may be null), shown to the user for review */
    public record Item(UUID transactionId, long expectedVersion, String previousCategory, String category) {
        public Item {
            if (transactionId == null) {
                throw new DomainValidationException("transactionId is required.");
            }
            if (expectedVersion < 0) {
                throw new DomainValidationException("expectedVersion must not be negative.");
            }
            previousCategory = TransactionLabels.category(previousCategory);
            category = TransactionLabels.category(category);
            if (category == null) {
                throw new DomainValidationException("category is required.");
            }
        }
    }

    public CategoryCorrectionsProposal {
        if (items == null || items.isEmpty() || items.size() > MAX_ITEMS) {
            throw new DomainValidationException("A category proposal has 1 to " + MAX_ITEMS + " items.");
        }
        Set<UUID> seen = new HashSet<>();
        for (Item item : items) {
            if (item == null) {
                throw new DomainValidationException("Items must not be null.");
            }
            if (!seen.add(item.transactionId())) {
                throw new DomainValidationException("Each transaction may appear only once.");
            }
        }
        items = List.copyOf(items);
    }

    @Override
    public ProposalKind proposalKind() {
        return ProposalKind.CATEGORY_CORRECTIONS;
    }
}
