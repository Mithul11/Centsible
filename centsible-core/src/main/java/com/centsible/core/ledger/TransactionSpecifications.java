package com.centsible.core.ledger;

import com.centsible.core.ledger.LedgerCommands.TransactionFilter;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Criteria for transaction search. The owner predicate is always applied first and cannot be omitted. */
final class TransactionSpecifications {

    private TransactionSpecifications() {
    }

    static Specification<LedgerTransaction> ownedBy(UUID userId, TransactionFilter filter) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("userId"), userId));

            if (filter.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.<LocalDate>get("transactionDate"), filter.from()));
            }
            if (filter.to() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.<LocalDate>get("transactionDate"), filter.to()));
            }
            if (filter.accountId() != null) {
                predicates.add(cb.or(
                        cb.equal(root.get("accountId"), filter.accountId()),
                        cb.equal(root.get("counterAccountId"), filter.accountId())));
            }
            if (filter.minAmount() != null) {
                predicates.add(cb.equal(root.get("currencyCode"), filter.minAmount().currency().getCurrencyCode()));
                predicates.add(cb.greaterThanOrEqualTo(root.<BigDecimal>get("amount"),
                        filter.minAmount().toBigDecimal()));
            }
            if (filter.maxAmount() != null) {
                predicates.add(cb.equal(root.get("currencyCode"), filter.maxAmount().currency().getCurrencyCode()));
                predicates.add(cb.lessThanOrEqualTo(root.<BigDecimal>get("amount"),
                        filter.maxAmount().toBigDecimal()));
            }
            if (filter.category() != null) {
                // Matches the transaction's own category or the category of any of its splits.
                String category = filter.category().toLowerCase(Locale.ROOT);
                Subquery<UUID> splitMatch = query.subquery(UUID.class);
                Root<TransactionSplit> split = splitMatch.from(TransactionSplit.class);
                splitMatch.select(split.get("id")).where(
                        cb.equal(split.get("transaction"), root),
                        cb.equal(cb.lower(split.get("category")), category));
                predicates.add(cb.or(
                        cb.equal(cb.lower(root.get("category")), category),
                        cb.exists(splitMatch)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
