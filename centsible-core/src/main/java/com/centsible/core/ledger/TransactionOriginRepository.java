package com.centsible.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}. */
public interface TransactionOriginRepository extends JpaRepository<TransactionOrigin, UUID> {

    Optional<TransactionOrigin> findByTransactionIdAndUserId(UUID transactionId, UUID userId);

    @Query("select o.dedupHash from TransactionOrigin o where o.userId = :userId and o.dedupHash in :hashes")
    List<String> findExistingHashes(@Param("userId") UUID userId, @Param("hashes") Collection<String> hashes);
}
