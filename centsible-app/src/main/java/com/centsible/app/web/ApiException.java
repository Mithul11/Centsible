package com.centsible.app.web;

import org.springframework.http.HttpStatus;

/** Base class for expected API errors. The message is safe to show to the client. */
public abstract class ApiException extends RuntimeException {

    private final HttpStatus status;

    protected ApiException(HttpStatus status, String detail) {
        super(detail);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
