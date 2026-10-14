package com.centsible.core.deals;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface DealAlertRepository extends JpaRepository<DealAlert, UUID> {

    List<DealAlert> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable page);
}
