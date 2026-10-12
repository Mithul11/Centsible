package com.centsible.app.auth;

import com.centsible.app.web.ApiException;
import org.springframework.http.HttpStatus;

/** Deliberately vague: never reveal whether the email or the password was wrong. */
public final class InvalidCredentialsException extends ApiException {
    public InvalidCredentialsException() {
        super(HttpStatus.UNAUTHORIZED, "Invalid email or password.");
    }
}
