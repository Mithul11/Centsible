package com.centsible.core.importing.email;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PendingEmailImportRepository extends JpaRepository<PendingEmailImport, UUID> {

    List<PendingEmailImport> findByUserIdAndStatusOrderByReceivedAtAsc(UUID userId, PendingEmailImport.Status status);

    /** Always scoped to the user: another user's ids simply are not found. */
    List<PendingEmailImport> findByUserIdAndIdIn(UUID userId, Collection<UUID> ids);

    boolean existsByUserIdAndMessageKey(UUID userId, String messageKey);
}
