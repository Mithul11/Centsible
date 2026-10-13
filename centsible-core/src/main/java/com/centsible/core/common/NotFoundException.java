package com.centsible.core.common;

/**
 * The resource does not exist <em>or belongs to another user</em>. The two cases are deliberately
 * indistinguishable so callers cannot probe for other users' IDs.
 */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String resource) {
        super(resource + " not found.");
    }
}
