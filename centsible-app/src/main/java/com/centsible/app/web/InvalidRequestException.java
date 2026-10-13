package com.centsible.app.web;

import org.springframework.http.HttpStatus;

/** A request value that passed Bean Validation but cannot be used (e.g. an unknown currency code). */
public final class InvalidRequestException extends ApiException {
    public InvalidRequestException(String detail) {
        super(HttpStatus.BAD_REQUEST, detail);
    }
}
