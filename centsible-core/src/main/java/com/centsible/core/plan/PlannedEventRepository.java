package com.centsible.core.plan;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}. */
public interface PlannedEventRepository extends JpaRepository<PlannedEvent, UUID> {

    Optional<PlannedEvent> findByIdAndUserId(UUID id, UUID userId);

    List<PlannedEvent> findByUserIdAndPlannedDateBetweenOrderByPlannedDateAscCreatedAtAsc(UUID userId, LocalDate from,
                                                                                         LocalDate to);
}
