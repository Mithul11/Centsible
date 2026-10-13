package com.centsible.core.budget;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}. */
public interface BudgetRepository extends JpaRepository<Budget, UUID> {

    Optional<Budget> findByIdAndUserId(UUID id, UUID userId);

    List<Budget> findByUserIdAndMonthStartOrderByCategoryAsc(UUID userId, LocalDate monthStart);

    long countByUserIdAndMonthStart(UUID userId, LocalDate monthStart);

    @Query("""
            select count(b) > 0 from Budget b
            where b.userId = :userId and b.monthStart = :monthStart and lower(b.category) = lower(:category)
            """)
    boolean existsForCategory(@Param("userId") UUID userId, @Param("monthStart") LocalDate monthStart,
                              @Param("category") String category);
}
