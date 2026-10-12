package com.centsible.app.pat;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;

import java.util.Collection;
import java.util.UUID;

/** An authenticated PAT request. The name is the user ID, matching session JWTs. */
public class PersonalAccessTokenAuthentication extends AbstractAuthenticationToken {

    private final UUID userId;
    private final UUID tokenId;

    public PersonalAccessTokenAuthentication(UUID userId, UUID tokenId,
                                             Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.userId = userId;
        this.tokenId = tokenId;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public Object getPrincipal() {
        return userId.toString();
    }

    public UUID getTokenId() {
        return tokenId;
    }
}
