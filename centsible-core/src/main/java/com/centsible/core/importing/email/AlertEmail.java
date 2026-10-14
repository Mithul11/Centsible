package com.centsible.core.importing.email;

import java.time.Instant;
import java.util.Objects;

/**
 * One fetched email, as untrusted data. The body is held in memory only for parsing: it is never stored or logged,
 * and {@link #toString()} deliberately leaves out the subject and body.
 *
 * @param messageId the provider's message id (only its hash is stored, to avoid importing a message twice)
 * @param from      the From header as received; used to pick the bank format, never trusted beyond that
 */
public record AlertEmail(String messageId, String from, String subject, String body, Instant receivedAt) {

    public AlertEmail {
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(receivedAt, "receivedAt");
        from = from == null ? "" : from;
        subject = subject == null ? "" : subject;
        body = body == null ? "" : body;
    }

    @Override
    public String toString() {
        return "AlertEmail[receivedAt=" + receivedAt + ", bodyLength=" + body.length() + "]";
    }
}
