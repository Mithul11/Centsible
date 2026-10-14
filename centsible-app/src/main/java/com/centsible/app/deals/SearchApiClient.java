package com.centsible.app.deals;

import com.centsible.core.deals.DealQuery;
import com.centsible.core.deals.DealSearchClient;
import com.centsible.core.deals.DealSearchException;
import com.centsible.core.deals.DealSearchHit;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Shared HTTP handling for the search API clients: a JSON body read through a byte cap, generic failures (the query,
 * key and response never reach logs or messages), and only API result fields used. No page is ever fetched.
 */
abstract class SearchApiClient implements DealSearchClient {

    private static final Logger log = LoggerFactory.getLogger(SearchApiClient.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern TAG = Pattern.compile("<[^>]{0,200}>");

    protected final RestClient http;
    private final int maxBytes;

    SearchApiClient(RestClient http, int maxBytes) {
        this.http = http;
        this.maxBytes = maxBytes;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public final List<DealSearchHit> search(DealQuery query, int maxResults) {
        try {
            JsonNode body = request(query, Math.min(Math.max(maxResults, 1), 10));
            return hits(body);
        } catch (RestClientException | IllegalStateException e) {
            log.warn("Deal search via {} failed ({})", provider(), e.getClass().getSimpleName());
            throw new DealSearchException(DealSearchException.FAILED);
        }
    }

    /** Sends the request and returns the parsed body (use {@link #readCapped}). */
    protected abstract JsonNode request(DealQuery query, int count);

    protected abstract List<DealSearchHit> hits(JsonNode body);

    /** Reads at most {@code maxBytes}; a larger body is rejected rather than truncated into broken JSON. */
    protected JsonNode readCapped(InputStream in) {
        try (InputStream body = in) {
            byte[] bytes = body.readNBytes(maxBytes + 1);
            if (bytes.length > maxBytes) {
                throw new IllegalStateException("search response too large");
            }
            return JSON.readTree(bytes);
        } catch (IOException e) {
            throw new IllegalStateException("unreadable search response");
        }
    }

    protected static String text(JsonNode node) {
        if (node == null || !node.isValueNode()) {
            return null;
        }
        String s = TAG.matcher(node.asText("")).replaceAll("");
        return s.isBlank() ? null : s.strip();
    }
}
