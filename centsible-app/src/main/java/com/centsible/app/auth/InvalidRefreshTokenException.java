package com.centsible.app.auth;

import com.centsible.app.web.ApiException;
import org.springframework.http.HttpStatus;

public final class InvalidRefreshTokenException extends ApiException {
    public InvalidRefreshTokenException() {
        super(HttpStatus.UNAUTHORIZED, "Refresh token is invalid, expired or revoked. Please log in again.");
    }
}
