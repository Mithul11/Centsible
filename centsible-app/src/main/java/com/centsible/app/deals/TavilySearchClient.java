package com.centsible.app.deals;

import com.centsible.core.deals.DealQuery;
import com.centsible.core.deals.DealSearchHit;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tavily Search API ({@code POST https://api.tavily.com/search}, Bearer key). Basic depth, no raw page content, no
 * generated answer, no images: only {@code title}, {@code url} and {@code content} (the snippet) of each result.
 * Tavily has no price field, so prices come only from text the result itself contains.
 */
class TavilySearchClient extends SearchApiClient {

    static final String URL = "https://api.tavily.com/search";

    private final String apiKey;

    TavilySearchClient(RestClient http, String apiKey, int maxBytes) {
        super(http, maxBytes);
        this.apiKey = apiKey;
    }

    @Override
    public String provider() {
        return "tavily";
    }

    @Override
    protected JsonNode request(DealQuery query, int count) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", query.value());
        body.put("max_results", count);
        body.put("search_depth", "basic");
        body.put("include_answer", false);
        body.put("include_raw_content", false);
        body.put("include_images", false);
        return http.post().uri(URL)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .body(body)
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
        for (JsonNode r : body.path("results")) {
            hits.add(new DealSearchHit(text(r.get("title")), text(r.get("url")), text(r.get("content")), null));
        }
        return hits;
    }
}
