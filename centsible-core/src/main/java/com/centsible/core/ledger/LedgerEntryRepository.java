package com.centsible.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Append-only access to ledger entries, always scoped by {@code userId}. Sums return null when there
 * are no entries; {@link AccountService} wraps them in {@code Money}.
 */
public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    List<LedgerEntry> findByUserIdAndTransactionIdOrderByAmountAsc(UUID userId, UUID transactionId);

    @Query("select sum(e.amount) from LedgerEntry e where e.userId = :userId and e.accountId = :accountId")
    BigDecimal sumForAccount(@Param("userId") UUID userId, @Param("accountId") UUID accountId);

    @Query("""
            select sum(e.amount) from LedgerEntry e
            where e.userId = :userId and e.accountId = :accountId and e.entryDate <= :asOf
            """)
    BigDecimal sumForAccountAsOf(@Param("userId") UUID userId, @Param("accountId") UUID accountId,
                                 @Param("asOf") LocalDate asOf);

    /** Rows of {@code [accountId (UUID), sum (BigDecimal)]}. */
    @Query("select e.accountId, sum(e.amount) from LedgerEntry e where e.userId = :userId group by e.accountId")
    List<Object[]> sumsByAccount(@Param("userId") UUID userId);

    /** Rows of {@code [entryDate (LocalDate), sum (BigDecimal)]}: an account's net change per day, inclusive range. */
    @Query("""
            select e.entryDate, sum(e.amount) from LedgerEntry e
            where e.userId = :userId and e.accountId = :accountId and e.entryDate between :from and :to
            group by e.entryDate order by e.entryDate
            """)
    List<Object[]> dailyNetChanges(@Param("userId") UUID userId, @Param("accountId") UUID accountId,
                                   @Param("from") LocalDate from, @Param("to") LocalDate to);
}
