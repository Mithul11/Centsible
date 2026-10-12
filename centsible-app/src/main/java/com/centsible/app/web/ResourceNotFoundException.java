package com.centsible.app.web;

import org.springframework.http.HttpStatus;

/**
 * Also used when an entity exists but belongs to another user, so callers cannot probe for
 * other users' IDs.
 */
public final class ResourceNotFoundException extends ApiException {
    public ResourceNotFoundException(String resource) {
        super(HttpStatus.NOT_FOUND, resource + " not found.");
    }
}
