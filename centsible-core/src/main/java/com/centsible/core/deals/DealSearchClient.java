package com.centsible.core.deals;

import java.util.List;

/**
 * A web search API (Tavily or Brave) used to find product offers. Implementations call the API only, never store
 * pages, and use only the result fields the API returns (title, url, snippet and a price when the API has one).
 * The query type guarantees that only sanitised product text is ever sent.
 */
public interface DealSearchClient {

    /** Provider label for logs and audit, e.g. {@code tavily}, {@code brave} or {@code none}. */
    String provider();

    /** False when no provider is configured; {@link #search} then always fails. */
    boolean enabled();

    /**
     * @throws DealSearchException when the provider is not configured, unreachable, slow or returns garbage; the
     *                             message never contains the query, the key or the response
     */
    List<DealSearchHit> search(DealQuery query, int maxResults);

    /** The client used when {@code CENTSIBLE_SEARCH_PROVIDER=none}. */
    static DealSearchClient disabled() {
        return new DealSearchClient() {
            @Override
            public String provider() {
                return "none";
            }

            @Override
            public boolean enabled() {
                return false;
            }

            @Override
            public List<DealSearchHit> search(DealQuery query, int maxResults) {
                throw new DealSearchException(DealSearchException.NOT_CONFIGURED);
            }
        };
    }
}
