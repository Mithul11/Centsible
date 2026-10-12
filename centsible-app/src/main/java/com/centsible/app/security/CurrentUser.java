package com.centsible.app.security;

import org.springframework.security.core.Authentication;

import java.util.UUID;

/** Reads the requesting user's ID. Both session JWTs and PATs use the user ID as the authentication name. */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static UUID id(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
