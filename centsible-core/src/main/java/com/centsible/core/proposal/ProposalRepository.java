package com.centsible.core.proposal;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}. No deletes are ever issued (a trigger forbids them too). */
public interface ProposalRepository extends JpaRepository<Proposal, UUID> {

    Optional<Proposal> findByIdAndUserId(UUID id, UUID userId);

    List<Proposal> findByUserIdOrderByCreatedAtDescIdAsc(UUID userId, Pageable page);

    List<Proposal> findByUserIdAndStatusOrderByCreatedAtDescIdAsc(UUID userId, ProposalStatus status, Pageable page);

    long countByUserIdAndStatus(UUID userId, ProposalStatus status);
}
