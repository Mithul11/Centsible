package com.centsible.core.mab;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}. */
public interface AccountMabRequirementRepository extends JpaRepository<AccountMabRequirement, UUID> {

    Optional<AccountMabRequirement> findByAccountIdAndUserId(UUID accountId, UUID userId);

    List<AccountMabRequirement> findByUserId(UUID userId);
}
