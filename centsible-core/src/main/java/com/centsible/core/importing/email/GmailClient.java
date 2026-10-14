package com.centsible.core.importing.email;

import java.time.Instant;
import java.util.List;

/**
 * Read-only access to a user's Gmail ({@code https://www.googleapis.com/auth/gmail.readonly} only). The real
 * implementation lives in centsible-app; tests use a fake. Implementations never log tokens or email bodies, and
 * never put them in exception messages.
 */
public interface GmailClient {

    String READONLY_SCOPE = "https://www.googleapis.com/auth/gmail.readonly";

    /** The Google consent URL for the read-only scope, carrying the one-time {@code state}. */
    String authorizationUrl(String state);

    /** Exchanges an authorization code for a refresh token (the only credential that is kept, encrypted). */
    String exchangeCode(String code);

    /**
     * Bank alert emails received after {@code since} from the supported banks' sender domains, oldest first,
     * at most {@code max}.
     */
    List<AlertEmail> fetchAlerts(String refreshToken, List<String> senderDomains, Instant since, int max);

    /** Best-effort revocation at Google when the user disconnects. */
    void revoke(String refreshToken);

    /** Any failure talking to Gmail. Messages are generic and never contain tokens or email content. */
    class GmailClientException extends RuntimeException {
        public GmailClientException(String message) {
            super(message, null, false, false);
        }
    }
}
