package com.centsible.app.auth;

import com.centsible.app.security.OpaqueTokens;
import com.centsible.app.security.TokenProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Family and rotation logic. The repository is mocked (persistence is covered by RefreshTokenRotationIT);
 * the transactional guarantee that reuse revocation commits despite the exception is only verifiable in the IT.
 */
class RefreshTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-03-15T10:00:00Z");
    private static final TokenProperties PROPERTIES = new TokenProperties(
            "centsible", Duration.ofMinutes(15), Duration.ofDays(30), null, null, true);

    private final RefreshTokenRepository repository = mock(RefreshTokenRepository.class);
    private final OpaqueTokens tokens = new OpaqueTokens();
    private final RefreshTokenService service =
            new RefreshTokenService(repository, tokens, PROPERTIES, Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID userId = UUID.randomUUID();
    private final UUID familyId = UUID.randomUUID();

    @BeforeEach
    void saveReturnsArgument() {
        when(repository.save(any(RefreshToken.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void new_session_starts_a_family_and_stores_only_the_hash() {
        String raw = service.issueForNewSession(userId);

        RefreshToken saved = captureSaved();
        assertThat(raw).startsWith(RefreshTokenService.TOKEN_PREFIX);
        assertThat(saved.getUserId()).isEqualTo(userId);
        assertThat(saved.getFamilyId()).isNotNull();
        assertThat(saved.getExpiresAt()).isEqualTo(Instant.parse("2026-04-14T10:00:00Z"));
        assertThat(saved.isRevoked()).isFalse();
        assertThat(tokenHashOf(saved)).isEqualTo(tokens.hash(raw)).isNotEqualTo(raw);
    }

    @Test
    void rotate_issues_successor_in_same_family_and_marks_current_replaced() {
        String raw = "cts_rt_current";
        RefreshToken current = token(raw, NOW.plus(Duration.ofDays(1)));

        RefreshTokenService.Rotation rotation = service.rotate(raw);

        RefreshToken successor = captureSaved();
        assertThat(rotation.userId()).isEqualTo(userId);
        assertThat(rotation.rawToken()).startsWith(RefreshTokenService.TOKEN_PREFIX).isNotEqualTo(raw);
        assertThat(successor.getFamilyId()).isEqualTo(familyId);
        assertThat(successor.getUserId()).isEqualTo(userId);
        assertThat(successor.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        assertThat(tokenHashOf(successor)).isEqualTo(tokens.hash(rotation.rawToken()));
        assertThat(current.getReplacedBy()).isEqualTo(successor.getId());
        assertThat(current.getRevokedAt()).isEqualTo(NOW);
        verify(repository, never()).revokeFamily(any(), any());
    }

    @Test
    void rejects_refresh_token_reuse_and_revokes_family() {
        String raw = "cts_rt_rotated";
        RefreshToken rotated = token(raw, NOW.plus(Duration.ofDays(1)));
        rotated.markReplaced(UUID.randomUUID(), NOW.minus(Duration.ofMinutes(5)));

        assertThatThrownBy(() -> service.rotate(raw)).isInstanceOf(InvalidRefreshTokenException.class);

        verify(repository).revokeFamily(familyId, NOW);
        verify(repository, never()).save(any());
    }

    @Test
    void rejects_token_at_exact_expiry_instant_without_revoking_family() {
        String raw = "cts_rt_expiring";
        token(raw, NOW);

        assertThatThrownBy(() -> service.rotate(raw)).isInstanceOf(InvalidRefreshTokenException.class);

        verify(repository, never()).revokeFamily(any(), any());
        verify(repository, never()).save(any());
    }

    @Test
    void accepts_token_one_second_before_expiry() {
        String raw = "cts_rt_almost";
        token(raw, NOW.plusSeconds(1));

        assertThat(service.rotate(raw).userId()).isEqualTo(userId);
    }

    @Test
    void rejects_unknown_token() {
        when(repository.findByTokenHash(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.rotate("cts_rt_unknown")).isInstanceOf(InvalidRefreshTokenException.class);
        verify(repository, never()).revokeFamily(any(), any());
    }

    @Test
    void revoke_session_revokes_family_of_own_token() {
        String raw = "cts_rt_mine";
        token(raw, NOW.plus(Duration.ofDays(1)));

        service.revokeSession(raw, userId);

        verify(repository).revokeFamily(familyId, NOW);
    }

    @Test
    void revoke_session_ignores_another_users_token() {
        String raw = "cts_rt_theirs";
        token(raw, NOW.plus(Duration.ofDays(1)));

        service.revokeSession(raw, UUID.randomUUID());

        verify(repository, never()).revokeFamily(any(), any());
    }

    private RefreshToken token(String raw, Instant expiresAt) {
        RefreshToken token = new RefreshToken(UUID.randomUUID(), userId, familyId, tokens.hash(raw),
                NOW.minus(Duration.ofDays(1)), expiresAt);
        when(repository.findByTokenHash(tokens.hash(raw))).thenReturn(Optional.of(token));
        return token;
    }

    private RefreshToken captureSaved() {
        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    /** RefreshToken has no hash getter; read the mapped field directly. */
    private static String tokenHashOf(RefreshToken token) {
        try {
            var field = RefreshToken.class.getDeclaredField("tokenHash");
            field.setAccessible(true);
            return (String) field.get(token);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
