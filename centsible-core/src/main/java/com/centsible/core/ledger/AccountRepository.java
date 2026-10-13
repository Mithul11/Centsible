package com.centsible.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}; there is deliberately no unscoped find-by-id in use. */
public interface AccountRepository extends JpaRepository<Account, UUID> {

    Optional<Account> findByIdAndUserId(UUID id, UUID userId);

    List<Account> findByUserIdAndTypeNotOrderByCreatedAtAscIdAsc(UUID userId, AccountType excluded);

    Optional<Account> findByUserIdAndTypeAndCurrencyCode(UUID userId, AccountType type, String currencyCode);

    /**
     * Creates the user's EXTERNAL account for a currency unless it already exists. Race-free: the
     * partial unique index on {@code (user_id, currency) WHERE type = 'EXTERNAL'} turns a concurrent
     * duplicate into a no-op.
     */
    @Modifying
    @Query(value = """
            INSERT INTO account (id, user_id, name, type, currency, created_at, version)
            VALUES (:id, :userId, 'External', 'EXTERNAL', :currency, :createdAt, 0)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertExternalAccountIfAbsent(@Param("id") UUID id, @Param("userId") UUID userId,
                                      @Param("currency") String currency, @Param("createdAt") Instant createdAt);
}
