package com.centsible.core.deals;

/** The search provider is missing or failed. Messages are generic: no query, key or response content. */
public class DealSearchException extends RuntimeException {

    public static final String NOT_CONFIGURED = "Deal search is not configured on this server.";
    public static final String FAILED = "The deal search service did not answer. Try again later.";

    public DealSearchException(String message) {
        super(message, null, false, false);
    }
}
