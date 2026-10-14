package com.centsible.core.deals;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every user-facing lookup is scoped by {@code userId}. */
public interface WatchItemRepository extends JpaRepository<WatchItem, UUID> {

    Optional<WatchItem> findByIdAndUserId(UUID id, UUID userId);

    List<WatchItem> findByUserIdOrderByCreatedAtDesc(UUID userId);

    long countByUserIdAndActiveTrue(UUID userId);

    /** For the daily job only. */
    @Query("select w.id from WatchItem w where w.active = true order by w.lastCheckedAt asc nulls first")
    List<UUID> findActiveIds();
}
