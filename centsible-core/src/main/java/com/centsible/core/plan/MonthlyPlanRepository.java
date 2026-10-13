package com.centsible.core.plan;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}. */
public interface MonthlyPlanRepository extends JpaRepository<MonthlyPlan, UUID> {

    Optional<MonthlyPlan> findByIdAndUserId(UUID id, UUID userId);

    List<MonthlyPlan> findByUserIdAndMonthStartOrderByCreatedAtAsc(UUID userId, LocalDate monthStart);

    List<MonthlyPlan> findByUserIdOrderByMonthStartDescCreatedAtAsc(UUID userId);

    boolean existsByUserIdAndMonthStartAndStatus(UUID userId, LocalDate monthStart, MonthlyPlan.Status status);
}
