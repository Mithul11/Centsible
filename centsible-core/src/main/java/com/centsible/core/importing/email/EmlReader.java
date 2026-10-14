package com.centsible.core.importing.email;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads a simple single-part {@code .eml} (headers, blank line, plain-text body), as used by the synthetic sample
 * alerts in {@code seed/emails}. Folded headers are joined; multipart and encoded bodies are not supported.
 */
public final class EmlReader {

    private EmlReader() {
    }

    public static AlertEmail read(byte[] eml) {
        String text = new String(eml, StandardCharsets.UTF_8).replace("\r\n", "\n");
        int split = text.indexOf("\n\n");
        String head = split < 0 ? text : text.substring(0, split);
        String body = split < 0 ? "" : text.substring(split + 2);
        Map<String, String> headers = new HashMap<>();
        String last = null;
        for (String line : List.of(head.split("\n"))) {
            if (!line.isEmpty() && Character.isWhitespace(line.charAt(0)) && last != null) {
                headers.merge(last, " " + line.strip(), String::concat);
                continue;
            }
            int colon = line.indexOf(':');
            if (colon > 0) {
                last = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
                headers.put(last, line.substring(colon + 1).strip());
            }
        }
        String messageId = headers.getOrDefault("message-id", "");
        if (messageId.isBlank()) {
            throw new IllegalArgumentException("The email has no Message-ID.");
        }
        return new AlertEmail(messageId, headers.get("from"), headers.get("subject"), body, date(headers.get("date")));
    }

    private static Instant date(String value) {
        if (value == null) {
            return Instant.EPOCH;
        }
        try {
            return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeParseException e) {
            return Instant.EPOCH;
        }
    }
}
