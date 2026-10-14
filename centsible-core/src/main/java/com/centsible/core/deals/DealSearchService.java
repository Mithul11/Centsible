package com.centsible.core.deals;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Runs a product search through the configured {@link DealSearchClient} and cleans the results: https links only,
 * tracking parameters removed, duplicates dropped, text trimmed, and at most {@value #MAX_OFFERS} offers. Prices are
 * the API's strings (or a price written in the result's own title/snippet), never computed.
 */
@Service
public class DealSearchService {

    public static final int MAX_OFFERS = 5;
    static final int REQUESTED_RESULTS = 8;
    static final int MAX_TITLE = 150;
    static final int MAX_SNIPPET = 300;
    private static final Pattern PRICE_TEXT = Pattern.compile("[₹\\p{L}\\p{N} .,:/-]{1,40}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    private final DealSearchClient client;
    private final Clock clock;

    public DealSearchService(DealSearchClient client, Clock clock) {
        this.client = client;
        this.clock = clock;
    }

    public boolean enabled() {
        return client.enabled();
    }

    public String provider() {
        return client.provider();
    }

    /** @throws DealSearchException when search is not configured or the provider fails */
    public DealSearchResult search(DealQuery query) {
        if (!client.enabled()) {
            throw new DealSearchException(DealSearchException.NOT_CONFIGURED);
        }
        List<DealSearchHit> hits = client.search(query, REQUESTED_RESULTS);
        Instant checkedAt = clock.instant();
        List<DealOffer> offers = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (DealSearchHit hit : hits == null ? List.<DealSearchHit>of() : hits) {
            if (offers.size() == MAX_OFFERS) {
                break;
            }
            if (hit == null) {
                continue;
            }
            String url = DealUrls.normalise(hit.url()).orElse(null);
            if (url == null || !seen.add(url)) {
                continue;
            }
            String title = clip(hit.title(), MAX_TITLE);
            String snippet = clip(hit.snippet(), MAX_SNIPPET);
            String price = priceText(hit.price(), title, snippet);
            BigDecimal value = price == null ? null : PriceParser.parse(price).orElse(null);
            offers.add(new DealOffer(DealUrls.storeOf(url), title, url, snippet, price, value, checkedAt));
        }
        return new DealSearchResult(query, checkedAt, offers);
    }

    private static String priceText(String apiPrice, String title, String snippet) {
        if (apiPrice != null && PRICE_TEXT.matcher(apiPrice.strip()).matches()) {
            return apiPrice.strip();
        }
        return PriceParser.findPriceText(title).or(() -> PriceParser.findPriceText(snippet)).orElse(null);
    }

    private static String clip(String text, int max) {
        if (text == null) {
            return "";
        }
        String s = CONTROL.matcher(text).replaceAll(" ").strip();
        return s.length() <= max ? s : s.substring(0, max);
    }
}
