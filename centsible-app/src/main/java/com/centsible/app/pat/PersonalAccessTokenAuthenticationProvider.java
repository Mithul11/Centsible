package com.centsible.app.pat;

import com.centsible.app.security.SecurityConfig;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.List;

/** Authenticates {@code Bearer cts_pat_...} tokens. PATs get only their own scopes, never session rights. */
@Component
public class PersonalAccessTokenAuthenticationProvider implements AuthenticationProvider {

    private final PersonalAccessTokenService tokenService;

    public PersonalAccessTokenAuthenticationProvider(PersonalAccessTokenService tokenService) {
        this.tokenService = tokenService;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        String rawToken = ((BearerTokenAuthenticationToken) authentication).getToken();
        PersonalAccessTokenService.AuthenticatedToken token = tokenService.authenticate(rawToken)
                .orElseThrow(() -> new InvalidBearerTokenException("Invalid, expired or revoked personal access token"));
        List<GrantedAuthority> authorities = token.scopes().stream()
                .<GrantedAuthority>map(scope -> new SimpleGrantedAuthority(SecurityConfig.SCOPE_AUTHORITY_PREFIX + scope.value()))
                .toList();
        PersonalAccessTokenAuthentication result =
                new PersonalAccessTokenAuthentication(token.userId(), token.tokenId(), authorities);
        result.setDetails(authentication.getDetails());
        return result;
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return BearerTokenAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
