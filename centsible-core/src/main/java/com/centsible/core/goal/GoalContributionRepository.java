package com.centsible.core.goal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Append-only. Every lookup is scoped by {@code userId}. */
public interface GoalContributionRepository extends JpaRepository<GoalContribution, UUID> {

    Optional<GoalContribution> findByIdAndUserId(UUID id, UUID userId);

    List<GoalContribution> findByUserIdAndGoalIdOrderByContributionDateAscCreatedAtAsc(UUID userId, UUID goalId);
}
