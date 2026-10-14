package com.centsible.app.deals;

import com.centsible.core.deals.DealQuery;
import com.centsible.core.deals.DealSearchHit;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.ArrayList;
import java.util.List;

/**
 * Brave Search web API ({@code GET https://api.search.brave.com/res/v1/web/search}, {@code X-Subscription-Token}).
 * Uses {@code web.results[].title/url/description}, plus a price string when the result carries product data
 * ({@code product.price}). India market, strict safe search.
 */
class BraveSearchClient extends SearchApiClient {

    static final String URL = "https://api.search.brave.com/res/v1/web/search";

    private final String apiKey;

    BraveSearchClient(RestClient http, String apiKey, int maxBytes) {
        super(http, maxBytes);
        this.apiKey = apiKey;
    }

    @Override
    public String provider() {
        return "brave";
    }

    @Override
    protected JsonNode request(DealQuery query, int count) {
        String uri = UriComponentsBuilder.fromUriString(URL)
                .queryParam("q", query.value())
                .queryParam("count", count)
                .queryParam("country", "IN")
                .queryParam("safesearch", "strict")
                .encode().build().toUriString();
        return http.get().uri(java.net.URI.create(uri))
                .header("X-Subscription-Token", apiKey)
                .accept(MediaType.APPLICATION_JSON)
                .exchange((req, res) -> {
                    if (!res.getStatusCode().is2xxSuccessful()) {
                        throw new IllegalStateException("search status " + res.getStatusCode().value());
                    }
                    return readCapped(res.getBody());
                });
    }

    @Override
    protected List<DealSearchHit> hits(JsonNode body) {
        List<DealSearchHit> hits = new ArrayList<>();
        for (JsonNode r : body.path("web").path("results")) {
            String price = text(r.path("product").get("price"));
            hits.add(new DealSearchHit(text(r.get("title")), text(r.get("url")), text(r.get("description")), price));
        }
        return hits;
    }
}
