package com.centsible.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}. Searches go through {@link TransactionSpecifications}. */
public interface LedgerTransactionRepository
        extends JpaRepository<LedgerTransaction, UUID>, JpaSpecificationExecutor<LedgerTransaction> {

    Optional<LedgerTransaction> findByIdAndUserId(UUID id, UUID userId);

    Optional<LedgerTransaction> findByUserIdAndReversesTransactionId(UUID userId, UUID reversesTransactionId);

    /** Rows of {@code [reversedTransactionId, reversalId]} for the given originals. */
    @Query("""
            select t.reversesTransactionId, t.id from LedgerTransaction t
            where t.userId = :userId and t.reversesTransactionId in :ids
            """)
    List<Object[]> findReversalsOf(@Param("userId") UUID userId, @Param("ids") Collection<UUID> ids);
}
