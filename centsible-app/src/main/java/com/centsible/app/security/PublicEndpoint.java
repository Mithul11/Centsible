package com.centsible.app.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an endpoint that is deliberately reachable without a scope check (it must also be
 * {@code permitAll} in {@link SecurityConfig}). Every other controller method needs
 * {@code @PreAuthorize} or {@link SessionOnly}; EndpointAuthorizationCoverageTest enforces this.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface PublicEndpoint {
}
