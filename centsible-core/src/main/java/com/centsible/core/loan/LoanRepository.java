package com.centsible.core.loan;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup is scoped by {@code userId}. */
public interface LoanRepository extends JpaRepository<Loan, UUID> {

    Optional<Loan> findByIdAndUserId(UUID id, UUID userId);

    List<Loan> findByUserIdOrderByCreatedAtAscIdAsc(UUID userId);

    long countByUserId(UUID userId);
}
