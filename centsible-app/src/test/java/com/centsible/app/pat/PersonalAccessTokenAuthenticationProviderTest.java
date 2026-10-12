package com.centsible.app.pat;

import com.centsible.app.security.SecurityConfig;
import com.centsible.core.auth.Scope;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PersonalAccessTokenAuthenticationProviderTest {

    private final PersonalAccessTokenService service = mock(PersonalAccessTokenService.class);
    private final PersonalAccessTokenAuthenticationProvider provider = new PersonalAccessTokenAuthenticationProvider(service);

    @Test
    void grants_only_the_tokens_scopes_and_never_the_session_authority() {
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        when(service.authenticate("cts_pat_ok")).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, tokenId,
                        EnumSet.of(Scope.TXN_READ, Scope.BUDGET_READ))));

        Authentication result = provider.authenticate(new BearerTokenAuthenticationToken("cts_pat_ok"));

        assertThat(result.isAuthenticated()).isTrue();
        assertThat(result.getName()).isEqualTo(userId.toString());
        assertThat(result.getCredentials()).isNull();
        assertThat(((PersonalAccessTokenAuthentication) result).getTokenId()).isEqualTo(tokenId);
        assertThat(result.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("SCOPE_txn:read", "SCOPE_budget:read")
                .doesNotContain(SecurityConfig.SESSION_AUTHORITY);
    }

    @Test
    void rejects_unknown_revoked_or_expired_token_as_invalid_bearer_token() {
        when(service.authenticate("cts_pat_dead")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> provider.authenticate(new BearerTokenAuthenticationToken("cts_pat_dead")))
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void supports_only_bearer_tokens() {
        assertThat(provider.supports(BearerTokenAuthenticationToken.class)).isTrue();
        assertThat(provider.supports(UsernamePasswordAuthenticationToken.class)).isFalse();
    }
}
