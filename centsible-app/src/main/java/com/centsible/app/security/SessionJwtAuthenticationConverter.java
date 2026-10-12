package com.centsible.app.security;

import com.centsible.core.auth.Scope;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.ArrayList;
import java.util.List;

/**
 * Maps the {@code scope} claim to {@code SCOPE_*} authorities and marks session tokens with
 * {@link SecurityConfig#SESSION_AUTHORITY}. The authentication name is the user ID.
 */
public class SessionJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        for (Scope scope : Scope.parse(jwt.getClaimAsString(AccessTokenIssuer.SCOPE_CLAIM))) {
            authorities.add(new SimpleGrantedAuthority(SecurityConfig.SCOPE_AUTHORITY_PREFIX + scope.value()));
        }
        if (AccessTokenIssuer.SESSION_TOKEN_USE.equals(jwt.getClaimAsString(AccessTokenIssuer.TOKEN_USE_CLAIM))) {
            authorities.add(new SimpleGrantedAuthority(SecurityConfig.SESSION_AUTHORITY));
        }
        return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
    }
}
