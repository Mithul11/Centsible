package com.centsible.app.deals;

import com.centsible.core.deals.DealSearchClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Picks the search provider from {@code CENTSIBLE_SEARCH_PROVIDER}. {@code none} (default) gives a disabled client:
 * the deals agent then answers "not configured" without calling the model, and the watch job does nothing. A chosen
 * provider without its key fails startup.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DealsProperties.class)
public class DealsConfig {

    private static final Logger log = LoggerFactory.getLogger(DealsConfig.class);

    @Bean
    @ConditionalOnMissingBean(DealSearchClient.class)
    DealSearchClient dealSearchClient(DealsProperties properties, RestClient.Builder builder) {
        return switch (properties.provider()) {
            case "none" -> {
                log.info("No deals search provider configured (CENTSIBLE_SEARCH_PROVIDER=none).");
                yield DealSearchClient.disabled();
            }
            case "tavily" -> new TavilySearchClient(http(properties, builder),
                    required(properties.tavilyApiKey(), "TAVILY_API_KEY"), properties.maxResponseBytes());
            case "brave" -> new BraveSearchClient(http(properties, builder),
                    required(properties.braveApiKey(), "BRAVE_SEARCH_API_KEY"), properties.maxResponseBytes());
            default -> throw new IllegalStateException(
                    "CENTSIBLE_SEARCH_PROVIDER must be tavily, brave or none.");
        };
    }

    static RestClient http(DealsProperties properties, RestClient.Builder builder) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        return builder.clone().requestFactory(factory).build();
    }

    private static String required(String key, String name) {
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("Deals search provider is set but " + name + " is missing.");
        }
        return key.strip();
    }
}
