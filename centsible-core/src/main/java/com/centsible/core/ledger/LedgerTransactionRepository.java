package com.centsible.core.ledger;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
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

    /**
     * {@code [date, kind, amount]} of the user's live transactions (neither a reversal nor reversed) on one account
     * between two dates, inclusive. Used to warn about likely duplicates of rows that have no reference.
     */
    @Query("""
            select t.transactionDate, t.kind, t.amount from LedgerTransaction t
            where t.userId = :userId and t.accountId = :accountId
              and t.transactionDate between :from and :to and t.reversesTransactionId is null
              and not exists (select r.id from LedgerTransaction r where r.reversesTransactionId = t.id)
            """)
    List<Object[]> findLiveAmounts(@Param("userId") UUID userId, @Param("accountId") UUID accountId,
                                   @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * The user's live transactions of one kind (neither a reversal nor reversed) between two dates, inclusive,
     * oldest first. A reversed transaction and its reversal cancel out, so both are left out.
     */
    @Query("""
            select t from LedgerTransaction t
            where t.userId = :userId and t.kind = :kind
              and t.transactionDate between :from and :to and t.reversesTransactionId is null
              and not exists (select r.id from LedgerTransaction r where r.reversesTransactionId = t.id)
            order by t.transactionDate asc, t.createdAt asc, t.id asc
            """)
    List<LedgerTransaction> findLive(@Param("userId") UUID userId, @Param("kind") TransactionKind kind,
                                     @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** The user's distinct transaction categories, at most {@code limit.getPageSize()} of them. */
    @Query("""
            select distinct t.category from LedgerTransaction t
            where t.userId = :userId and t.category is not null
            order by t.category
            """)
    List<String> findDistinctCategories(@Param("userId") UUID userId, Pageable limit);

    /** The distinct categories of the user's transaction splits, at most {@code limit.getPageSize()} of them. */
    @Query("""
            select distinct s.category from TransactionSplit s join s.transaction t
            where t.userId = :userId and s.category is not null
            order by s.category
            """)
    List<String> findDistinctSplitCategories(@Param("userId") UUID userId, Pageable limit);
}
