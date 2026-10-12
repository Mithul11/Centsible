package com.centsible.app.pat;

import com.centsible.app.web.ApiException;
import org.springframework.http.HttpStatus;

public final class InvalidScopeException extends ApiException {
    public InvalidScopeException(String message) {
        super(HttpStatus.BAD_REQUEST, message);
    }
}
