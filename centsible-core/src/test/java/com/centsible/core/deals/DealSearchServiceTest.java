package com.centsible.core.deals;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DealSearchServiceTest {

    static final Instant NOW = Instant.parse("2026-10-14T06:30:00Z");

    /** No network: returns the given hits and records the queries. */
    static final class StubClient implements DealSearchClient {
        final List<String> queries = new ArrayList<>();
        List<DealSearchHit> hits;

        StubClient(List<DealSearchHit> hits) {
            this.hits = hits;
        }

        @Override
        public String provider() {
            return "stub";
        }

        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public List<DealSearchHit> search(DealQuery query, int maxResults) {
            queries.add(query.value());
            return hits;
        }
    }

    static DealSearchHit hit(String url, String price) {
        return new DealSearchHit("Title " + url, url, "snippet", price);
    }

    @Test
    void cleansDedupesAndCapsOffers() {
        StubClient client = new StubClient(List.of(
                hit("https://www.amazon.in/a?utm_source=x", "₹1,299"),
                hit("https://www.amazon.in/a", "₹1,199"),
                hit("http://insecure.in/a", "₹1"),
                hit("https://b.in/1", "Rs. 999"),
                hit("https://c.in/1", "<b>not a price</b>"),
                hit("https://d.in/1", null),
                hit("https://e.in/1", "garbage"),
                hit("https://f.in/1", "₹5")));
        DealSearchResult result = new DealSearchService(client, Clock.fixed(NOW, ZoneOffset.UTC))
                .search(DealQuery.of("usb c cable"));

        assertThat(client.queries).containsExactly("usb c cable");
        assertThat(result.offers()).hasSize(DealSearchService.MAX_OFFERS)
                .extracting(DealOffer::url).containsExactly("https://www.amazon.in/a", "https://b.in/1",
                        "https://c.in/1", "https://d.in/1", "https://e.in/1");
        assertThat(result.offers()).allSatisfy(o -> assertThat(o.checkedAt()).isEqualTo(NOW));
        assertThat(result.offers().get(0).store()).isEqualTo("amazon.in");
        assertThat(result.offers().get(0).price()).isEqualTo("₹1,299");
        assertThat(result.offers().get(2).price()).isNull();
        assertThat(result.offers().get(4).price()).isEqualTo("garbage");
        assertThat(result.offers().get(4).priceValue()).isNull();
        assertThat(result.cheapest()).hasValueSatisfying(o ->
                assertThat(o.priceValue()).isEqualByComparingTo(new BigDecimal("999")));
    }

    @Test
    void takesAPriceFromTheSnippetVerbatimWhenTheApiHasNone() {
        StubClient client = new StubClient(List.of(
                new DealSearchHit("TV", "https://x.in/tv", "Deal price ₹42,990 today", null)));
        DealOffer offer = new DealSearchService(client, Clock.fixed(NOW, ZoneOffset.UTC))
                .search(DealQuery.of("smart TV")).offers().get(0);
        assertThat(offer.price()).isEqualTo("₹42,990");
        assertThat(offer.priceValue()).isEqualByComparingTo("42990");
    }

    @Test
    void disabledProviderFailsWithoutSearching() {
        DealSearchService service = new DealSearchService(DealSearchClient.disabled(), Clock.systemUTC());
        assertThat(service.enabled()).isFalse();
        assertThatThrownBy(() -> service.search(DealQuery.of("smart TV")))
                .isInstanceOf(DealSearchException.class).hasMessage(DealSearchException.NOT_CONFIGURED);
    }
}
