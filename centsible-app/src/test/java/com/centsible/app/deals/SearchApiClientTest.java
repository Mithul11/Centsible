package com.centsible.app.deals;

import com.centsible.core.deals.DealQuery;
import com.centsible.core.deals.DealSearchClient;
import com.centsible.core.deals.DealSearchException;
import com.centsible.core.deals.DealSearchHit;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestToUriTemplate;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Tavily and Brave clients against a mocked server: no network. */
class SearchApiClientTest {

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    @Test
    void tavilySendsOnlyTheQueryAndReadsResultFields() {
        server.expect(requestTo(TavilySearchClient.URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer tvly-test"))
                .andExpect(content().json("{\"query\":\"air fryer\",\"max_results\":8,\"search_depth\":\"basic\","
                        + "\"include_answer\":false,\"include_raw_content\":false,\"include_images\":false}", true))
                .andRespond(withSuccess("{\"results\":[{\"title\":\"Air fryer <b>4L</b>\",\"url\":"
                        + "\"https://a.in/x\",\"content\":\"Now ₹4,999\",\"raw_content\":\"ignored\"}]}",
                        MediaType.APPLICATION_JSON));

        List<DealSearchHit> hits = new TavilySearchClient(builder.build(), "tvly-test", 4096)
                .search(DealQuery.of("air fryer"), 8);

        assertThat(hits).containsExactly(new DealSearchHit("Air fryer 4L", "https://a.in/x", "Now ₹4,999", null));
        server.verify();
    }

    @Test
    void braveUsesTheSubscriptionHeaderAndProductPrice() {
        server.expect(requestToUriTemplate(BraveSearchClient.URL + "?q={q}&count=5&country=IN&safesearch=strict",
                        "air fryer"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Subscription-Token", "brave-test"))
                .andRespond(withSuccess("{\"web\":{\"results\":[{\"title\":\"Fryer\",\"url\":\"https://b.in/y\","
                        + "\"description\":\"<strong>Best</strong> fryer\",\"product\":{\"price\":\"₹3,999\"}}]}}",
                        MediaType.APPLICATION_JSON));

        List<DealSearchHit> hits = new BraveSearchClient(builder.build(), "brave-test", 4096)
                .search(DealQuery.of("air fryer"), 5);

        assertThat(hits).containsExactly(new DealSearchHit("Fryer", "https://b.in/y", "Best fryer", "₹3,999"));
    }

    @Test
    void oversizedErrorAndGarbageResponsesBecomeAGenericFailure() {
        DealSearchClient client = new TavilySearchClient(builder.build(), "tvly-test", 1024);
        server.expect(requestTo(TavilySearchClient.URL))
                .andRespond(withSuccess("{\"results\":[{\"title\":\"" + "x".repeat(2000) + "\"}]}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(TavilySearchClient.URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        server.expect(requestTo(TavilySearchClient.URL)).andRespond(withSuccess("not json",
                MediaType.APPLICATION_JSON));

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> client.search(DealQuery.of("air fryer"), 8))
                    .isInstanceOf(DealSearchException.class).hasMessage(DealSearchException.FAILED);
        }
        server.verify();
    }

    @Test
    void providerNoneIsDisabledAndAMissingKeyFailsStartup() {
        DealsConfig config = new DealsConfig();
        assertThat(config.dealSearchClient(props("none", null), RestClient.builder()).enabled()).isFalse();
        assertThat(config.dealSearchClient(props(null, null), RestClient.builder()).enabled()).isFalse();
        assertThat(config.dealSearchClient(props("tavily", "k"), RestClient.builder()).provider()).isEqualTo("tavily");
        assertThatThrownBy(() -> config.dealSearchClient(props("tavily", " "), RestClient.builder()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("TAVILY_API_KEY");
        assertThatThrownBy(() -> config.dealSearchClient(props("brave", null), RestClient.builder()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("BRAVE_SEARCH_API_KEY");
        assertThatThrownBy(() -> config.dealSearchClient(props("google", "k"), RestClient.builder()))
                .isInstanceOf(IllegalStateException.class);
    }

    private static DealsProperties props(String provider, String key) {
        return new DealsProperties(provider, key, key, null, null, null, null);
    }
}
