package com.centsible.app.gmail;

import com.centsible.core.importing.email.GmailClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * Gmail wiring. The client and token cipher exist only with {@code centsible.gmail.enabled=true}, and then the
 * client id, secret, redirect URI and a 32-byte encryption key are required: startup fails without them.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GmailProperties.class)
public class GmailConfig {

    static final String ENABLED = "centsible.gmail.enabled";

    @Bean
    @ConditionalOnProperty(name = ENABLED, havingValue = "true")
    TokenCipher gmailTokenCipher(GmailProperties properties) {
        return new TokenCipher(properties.tokenEncryptionKey());
    }

    @Bean
    @ConditionalOnProperty(name = ENABLED, havingValue = "true")
    @ConditionalOnMissingBean(GmailClient.class)
    GmailClient gmailClient(GmailProperties properties, RestClient.Builder builder) {
        if (blank(properties.clientId()) || blank(properties.clientSecret()) || blank(properties.redirectUri())) {
            throw new IllegalStateException(
                    "Gmail import is enabled but GMAIL_CLIENT_ID, GMAIL_CLIENT_SECRET or GMAIL_REDIRECT_URI is missing.");
        }
        return new GmailRestClient(properties, builder);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
