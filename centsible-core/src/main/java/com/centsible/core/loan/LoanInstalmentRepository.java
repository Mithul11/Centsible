package com.centsible.core.loan;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** Stored schedules. Every lookup is scoped by {@code userId}. */
public interface LoanInstalmentRepository extends JpaRepository<LoanInstalment, LoanInstalment.Key> {

    List<LoanInstalment> findByUserIdAndLoanIdOrderByInstalmentNoAsc(UUID userId, UUID loanId);
}
