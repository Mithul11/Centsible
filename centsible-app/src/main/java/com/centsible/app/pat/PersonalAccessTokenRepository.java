package com.centsible.app.pat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PersonalAccessTokenRepository extends JpaRepository<PersonalAccessToken, UUID> {

    Optional<PersonalAccessToken> findByTokenHash(String tokenHash);

    Optional<PersonalAccessToken> findByIdAndUserId(UUID id, UUID userId);

    List<PersonalAccessToken> findByUserIdOrderByCreatedAtDesc(UUID userId);
}
