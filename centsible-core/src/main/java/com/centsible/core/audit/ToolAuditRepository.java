package com.centsible.core.audit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** Append-only; every lookup is scoped by {@code userId}. */
public interface ToolAuditRepository extends JpaRepository<ToolAuditEntry, UUID> {

    List<ToolAuditEntry> findTop100ByUserIdOrderByCreatedAtDesc(UUID userId);
}
