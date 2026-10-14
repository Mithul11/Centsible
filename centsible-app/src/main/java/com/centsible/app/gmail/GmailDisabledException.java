package com.centsible.app.gmail;

import com.centsible.app.web.ApiException;
import org.springframework.http.HttpStatus;

/** Gmail import is switched off on this server ({@code centsible.gmail.enabled=false}). */
public class GmailDisabledException extends ApiException {

    public GmailDisabledException() {
        super(HttpStatus.SERVICE_UNAVAILABLE, "Gmail import is not enabled on this server.");
    }
}
