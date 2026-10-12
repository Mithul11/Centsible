package com.centsible.app.auth;

import com.centsible.app.web.ApiException;
import org.springframework.http.HttpStatus;

public final class EmailAlreadyRegisteredException extends ApiException {
    public EmailAlreadyRegisteredException() {
        super(HttpStatus.CONFLICT, "An account with this email already exists.");
    }
}
