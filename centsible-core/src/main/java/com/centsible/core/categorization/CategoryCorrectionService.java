package com.centsible.core.categorization;

import com.centsible.core.categorization.CategoryRuleService.RuleView;
import com.centsible.core.ledger.LedgerCommands.UpdateDetails;
import com.centsible.core.ledger.TransactionLabels;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.ledger.TransactionView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * A user changing a transaction's category. The new category is saved on the transaction (description, tags and
 * splits unchanged, guarded by the expected version) and, so the same merchant is categorised the same way next
 * time, a CONTAINS rule on the description's merchant word is created or updated. Both happen in one
 * database transaction.
 */
@Service
public class CategoryCorrectionService {

    private final TransactionService transactions;
    private final CategoryRuleService rules;

    public CategoryCorrectionService(TransactionService transactions, CategoryRuleService rules) {
        this.transactions = transactions;
        this.rules = rules;
    }

    /** @param rule the rule created or updated; null when no rule was requested or no merchant word was found */
    public record Correction(TransactionView transaction, RuleView rule) {
    }

    @Transactional
    public Correction correct(UUID userId, UUID transactionId, long expectedVersion, String category,
                              boolean createRule) {
        String normalized = TransactionLabels.category(category);
        if (normalized == null) {
            throw new com.centsible.core.common.DomainValidationException("category is required.");
        }
        TransactionView current = transactions.get(userId, transactionId);
        TransactionView updated = transactions.updateDetails(userId, transactionId, new UpdateDetails(expectedVersion,
                current.description(), normalized, current.tags(), current.splits()));
        RuleView rule = null;
        String merchantKey = MerchantKeys.of(current.description());
        if (createRule && merchantKey != null) {
            rule = rules.upsertFromCorrection(userId, merchantKey, normalized);
        }
        return new Correction(updated, rule);
    }
}
