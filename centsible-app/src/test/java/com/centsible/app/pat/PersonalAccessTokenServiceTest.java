package com.centsible.app.pat;

import com.centsible.app.security.OpaqueTokens;
import com.centsible.app.web.ResourceNotFoundException;
import com.centsible.core.auth.Scope;
import com.centsible.testsupport.MutableClock;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Repository mocked; end-to-end behaviour (hash lookup in Postgres, HTTP) is in PersonalAccessTokenIT. */
class PersonalAccessTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-03-15T10:00:00Z");

    private final PersonalAccessTokenRepository repository = mock(PersonalAccessTokenRepository.class);
    private final OpaqueTokens tokens = new OpaqueTokens();
    private final MutableClock clock = new MutableClock(NOW);
    private final PersonalAccessTokenService service = new PersonalAccessTokenService(repository, tokens, clock);

    private final UUID userId = UUID.randomUUID();

    @Test
    void create_stores_hash_display_prefix_scopes_and_expiry() {
        PersonalAccessTokenService.CreatedToken created =
                service.create(userId, "  laptop  ", List.of("budget:read", "txn:read"), 7);

        ArgumentCaptor<PersonalAccessToken> captor = ArgumentCaptor.forClass(PersonalAccessToken.class);
        verify(repository).save(captor.capture());
        PersonalAccessToken saved = captor.getValue();
        String raw = created.rawToken();

        assertThat(raw).startsWith(PersonalAccessTokenService.TOKEN_PREFIX);
        assertThat(saved.getUserId()).isEqualTo(userId);
        assertThat(saved.getName()).isEqualTo("laptop");
        assertThat(saved.getScopes()).containsExactlyInAnyOrder(Scope.TXN_READ, Scope.BUDGET_READ);
        assertThat(saved.getCreatedAt()).isEqualTo(NOW);
        assertThat(saved.getExpiresAt()).isEqualTo(Instant.parse("2026-03-22T10:00:00Z"));
        assertThat(saved.getTokenPrefix()).isEqualTo(raw.substring(0, 14)).hasSize(14);
        assertThat(tokenHashOf(saved)).isEqualTo(tokens.hash(raw));
    }

    @Test
    void create_rejects_unknown_scope() {
        assertThatThrownBy(() -> service.create(userId, "x", List.of("txn:read", "admin"), 7))
                .isInstanceOf(InvalidScopeException.class)
                .hasMessage("Unknown scope: admin");
        verify(repository, never()).save(any());
    }

    @Test
    void create_rejects_empty_scope_set() {
        assertThatThrownBy(() -> service.create(userId, "x", List.of(), 7))
                .isInstanceOf(InvalidScopeException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void authenticate_returns_owner_and_scopes_and_records_use() {
        String raw = "cts_pat_valid";
        PersonalAccessToken token = stored(raw, NOW.plus(Duration.ofDays(1)));

        Optional<PersonalAccessTokenService.AuthenticatedToken> result = service.authenticate(raw);

        assertThat(result).hasValueSatisfying(auth -> {
            assertThat(auth.userId()).isEqualTo(userId);
            assertThat(auth.tokenId()).isEqualTo(token.getId());
            assertThat(auth.scopes()).containsExactly(Scope.TXN_READ);
        });
        assertThat(token.getLastUsedAt()).isEqualTo(NOW);
    }

    @Test
    void authenticate_rejects_revoked_token() {
        String raw = "cts_pat_revoked";
        PersonalAccessToken token = stored(raw, NOW.plus(Duration.ofDays(1)));
        token.revoke(NOW.minusSeconds(1));

        assertThat(service.authenticate(raw)).isEmpty();
        assertThat(token.getLastUsedAt()).isNull();
    }

    @Test
    void authenticate_rejects_token_at_exact_expiry_instant() {
        String raw = "cts_pat_expiring";
        stored(raw, NOW);

        assertThat(service.authenticate(raw)).isEmpty();
    }

    @Test
    void authenticate_rejects_token_after_clock_passes_expiry() {
        String raw = "cts_pat_aging";
        stored(raw, NOW.plus(Duration.ofDays(1)));
        assertThat(service.authenticate(raw)).isPresent();

        clock.advance(Duration.ofDays(1));

        assertThat(service.authenticate(raw)).isEmpty();
    }

    @Test
    void authenticate_rejects_unknown_token() {
        when(repository.findByTokenHash(any())).thenReturn(Optional.empty());

        assertThat(service.authenticate("cts_pat_unknown")).isEmpty();
    }

    @Test
    void revoke_is_scoped_to_owner_and_reports_not_found_for_others() {
        UUID tokenId = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();
        when(repository.findByIdAndUserId(tokenId, otherUser)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.revoke(otherUser, tokenId)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void revoke_keeps_original_revocation_time() {
        String raw = "cts_pat_twice";
        PersonalAccessToken token = stored(raw, NOW.plus(Duration.ofDays(1)));
        when(repository.findByIdAndUserId(token.getId(), userId)).thenReturn(Optional.of(token));

        service.revoke(userId, token.getId());
        clock.advance(Duration.ofHours(1));
        service.revoke(userId, token.getId());

        assertThat(token.getRevokedAt()).isEqualTo(NOW);
    }

    private PersonalAccessToken stored(String raw, Instant expiresAt) {
        PersonalAccessToken token = new PersonalAccessToken(UUID.randomUUID(), userId, "test",
                raw.substring(0, 8), tokens.hash(raw), java.util.EnumSet.of(Scope.TXN_READ),
                NOW.minus(Duration.ofDays(1)), expiresAt);
        when(repository.findByTokenHash(tokens.hash(raw))).thenReturn(Optional.of(token));
        return token;
    }

    private static String tokenHashOf(PersonalAccessToken token) {
        try {
            var field = PersonalAccessToken.class.getDeclaredField("tokenHash");
            field.setAccessible(true);
            return (String) field.get(token);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
