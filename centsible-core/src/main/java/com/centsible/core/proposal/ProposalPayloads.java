package com.centsible.core.proposal;

import com.centsible.core.common.DomainValidationException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.util.Objects;

/**
 * JSON form of proposal payloads. Reading is strict: the JSON must map onto the kind's record exactly (unknown or
 * missing primitive fields fail) and the record's own validation runs again, so a stored payload can never be
 * applied in a shape the code did not write.
 */
public final class ProposalPayloads {

    public static final int MAX_JSON_LENGTH = 32_768;

    private static final ObjectMapper JSON = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private ProposalPayloads() {
    }

    public static String toJson(ProposalPayload payload) {
        Objects.requireNonNull(payload, "payload");
        String json;
        try {
            json = JSON.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Proposal payload could not be written as JSON", e);
        }
        if (json.length() > MAX_JSON_LENGTH) {
            throw new DomainValidationException("The proposal is too large.");
        }
        return json;
    }

    /** @throws DomainValidationException when the JSON does not match the kind's record or fails its validation */
    public static ProposalPayload fromJson(ProposalKind kind, String json) {
        Objects.requireNonNull(kind, "kind");
        if (json == null || json.length() > MAX_JSON_LENGTH) {
            throw new DomainValidationException("The proposal payload is missing or too large.");
        }
        try {
            return JSON.readValue(json, kind.payloadType());
        } catch (JsonProcessingException e) {
            for (Throwable t = e.getCause(); t != null && t != t.getCause(); t = t.getCause()) {
                if (t instanceof DomainValidationException invalid) {
                    throw invalid;
                }
            }
            throw new DomainValidationException("The proposal payload does not match " + kind + ".");
        }
    }
}
