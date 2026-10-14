package com.centsible.app.gmail;

import com.centsible.core.importing.email.AlertEmail;
import com.centsible.core.importing.email.GmailClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * {@link GmailClient} over Google's OAuth 2.0 and Gmail REST APIs with Spring's {@link RestClient} (no Google client
 * libraries). Requests only {@value GmailClient#READONLY_SCOPE} and refuses a grant carrying any other scope.
 * Tokens are only ever sent in request bodies or the Authorization header, never URLs, and failures are reported
 * with a generic message and no cause, so nothing sensitive reaches logs or responses.
 */
public class GmailRestClient implements GmailClient {

    static final String AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    static final String REVOKE_URL = "https://oauth2.googleapis.com/revoke";
    static final String API = "https://gmail.googleapis.com/gmail/v1/users/me";

    private final GmailProperties properties;
    private final RestClient http;

    public GmailRestClient(GmailProperties properties, RestClient.Builder builder) {
        this.properties = properties;
        this.http = builder.build();
    }

    @Override
    public String authorizationUrl(String state) {
        return UriComponentsBuilder.fromUriString(AUTH_URL)
                .queryParam("client_id", properties.clientId())
                .queryParam("redirect_uri", properties.redirectUri())
                .queryParam("response_type", "code")
                .queryParam("scope", READONLY_SCOPE)
                .queryParam("access_type", "offline")
                .queryParam("prompt", "consent")
                .queryParam("state", state)
                .encode().build().toUriString();
    }

    @Override
    public String exchangeCode(String code) {
        JsonNode token = tokenRequest("authorization_code", "code", code, true);
        String scope = token.path("scope").asText("");
        if (!Set.of(scope.split(" ")).equals(Set.of(READONLY_SCOPE)) || !token.hasNonNull("refresh_token")) {
            throw new GmailClientException("Gmail did not grant read-only offline access.");
        }
        return token.get("refresh_token").asText();
    }

    @Override
    public List<AlertEmail> fetchAlerts(String refreshToken, List<String> senderDomains, Instant since, int max) {
        String access = tokenRequest("refresh_token", "refresh_token", refreshToken, false).path("access_token").asText();
        String query = "from:(" + String.join(" OR ", senderDomains) + ") after:" + since.getEpochSecond();
        JsonNode list = get(access, UriComponentsBuilder.fromUriString(API + "/messages")
                .queryParam("q", query).queryParam("maxResults", max).encode().build().toUriString());
        List<AlertEmail> emails = new ArrayList<>();
        for (JsonNode ref : list.path("messages")) {
            String id = ref.path("id").asText("");
            if (!id.matches("[A-Za-z0-9_-]{1,64}")) {
                continue;
            }
            JsonNode message = get(access, API + "/messages/" + id + "?format=full");
            try {
                emails.add(toAlertEmail(message));
            } catch (IllegalArgumentException | NullPointerException undecodable) {
                // Skipped: an undecodable message is not an alert we can read. Nothing about it is logged.
            }
        }
        Collections.reverse(emails);
        return emails;
    }

    @Override
    public void revoke(String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("token", refreshToken);
        try {
            http.post().uri(REVOKE_URL).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                    .retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            throw new GmailClientException("Gmail token revocation failed.");
        }
    }

    private JsonNode tokenRequest(String grantType, String field, String value, boolean withRedirect) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", grantType);
        form.add(field, value);
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        if (withRedirect) {
            form.add("redirect_uri", properties.redirectUri());
        }
        try {
            return http.post().uri(TOKEN_URL).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                    .retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            throw new GmailClientException("Gmail authorization failed.");
        }
    }

    private JsonNode get(String accessToken, String uri) {
        try {
            return http.get().uri(java.net.URI.create(uri)).headers(h -> h.setBearerAuth(accessToken))
                    .retrieve().body(JsonNode.class);
        } catch (RestClientException | IllegalArgumentException e) {
            throw new GmailClientException("Gmail request failed.");
        }
    }

    static AlertEmail toAlertEmail(JsonNode message) {
        JsonNode payload = message.path("payload");
        String from = null;
        String subject = null;
        for (JsonNode header : payload.path("headers")) {
            String name = header.path("name").asText();
            if ("From".equalsIgnoreCase(name)) {
                from = header.path("value").asText();
            } else if ("Subject".equalsIgnoreCase(name)) {
                subject = header.path("value").asText();
            }
        }
        Instant received = Instant.ofEpochMilli(message.path("internalDate").asLong(0));
        return new AlertEmail(message.path("id").asText(), from, subject, plainText(payload), received);
    }

    /** The first text/plain part, base64url-decoded; an HTML-only body is reduced to its text. */
    static String plainText(JsonNode payload) {
        String plain = firstPart(payload, "text/plain");
        if (!plain.isEmpty()) {
            return plain;
        }
        String html = firstPart(payload, "text/html");
        return html.replaceAll("(?s)<(script|style)[^>]*>.*?</\\1>", " ").replaceAll("<[^>]{0,500}>", " ");
    }

    private static String firstPart(JsonNode part, String mimeType) {
        String data = part.path("body").path("data").asText("");
        if (part.path("mimeType").asText("").startsWith(mimeType) && !data.isEmpty()) {
            return new String(Base64.getUrlDecoder().decode(data), StandardCharsets.UTF_8);
        }
        for (JsonNode child : part.path("parts")) {
            String text = firstPart(child, mimeType);
            if (!text.isEmpty()) {
                return text;
            }
        }
        return "";
    }
}
