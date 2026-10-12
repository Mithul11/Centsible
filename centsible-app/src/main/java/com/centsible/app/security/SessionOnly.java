package com.centsible.app.security;

import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Only interactive session tokens may call this endpoint; personal access tokens are rejected with 403
 * whatever their scopes. Use for account and credential management.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("hasAuthority('" + SecurityConfig.SESSION_AUTHORITY + "')")
public @interface SessionOnly {
}
