package com.centsible.core.goal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}. */
public interface SavingsGoalRepository extends JpaRepository<SavingsGoal, UUID> {

    Optional<SavingsGoal> findByIdAndUserId(UUID id, UUID userId);

    List<SavingsGoal> findByUserIdOrderByTargetDateAscCreatedAtAsc(UUID userId);

    /** Goals that are not archived. */
    List<SavingsGoal> findByUserIdAndArchivedAtIsNullOrderByTargetDateAscCreatedAtAsc(UUID userId);

    long countByUserId(UUID userId);
}
