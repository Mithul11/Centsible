package com.centsible.app.gmail;

import com.centsible.core.importing.email.AlertEmail;
import com.centsible.core.importing.email.GmailClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/** Offline checks of the real client: the consent URL asks for read-only access only; messages decode. */
class GmailRestClientTest {

    private final GmailRestClient client = new GmailRestClient(new GmailProperties(true, "client-1",
            "secret-not-in-url", "http://localhost:5173/cb", GmailConnectionServiceTest.KEY, null, null, null),
            RestClient.builder());

    @Test
    void consent_url_requests_only_the_readonly_scope_and_never_the_secret() {
        String url = client.authorizationUrl("state-123");

        assertThat(url).startsWith(GmailRestClient.AUTH_URL)
                .contains("scope=https://www.googleapis.com/auth/gmail.readonly")
                .contains("access_type=offline").contains("state=state-123").contains("client_id=client-1")
                .doesNotContain("secret-not-in-url").doesNotContain("gmail.modify").doesNotContain("mail.google.com");
        assertThat(GmailClient.READONLY_SCOPE).isEqualTo("https://www.googleapis.com/auth/gmail.readonly");
    }

    @Test
    void multipart_message_yields_the_plain_text_part() throws Exception {
        String text = Base64.getUrlEncoder().encodeToString(
                "INR 349.00 debited from A/c **0002".getBytes(StandardCharsets.UTF_8));
        JsonNode message = new ObjectMapper().readTree("""
                {"id":"m-1","internalDate":"1772460900000","payload":{"mimeType":"multipart/alternative",
                 "headers":[{"name":"From","value":"Kestrel <noreply@kestrelsamplebank.example>"},
                            {"name":"Subject","value":"Alert"}],
                 "parts":[{"mimeType":"text/html","body":{"data":"PGI-aGk8L2I-"}},
                          {"mimeType":"text/plain","body":{"data":"%s"}}]}}""".formatted(text));

        AlertEmail email = GmailRestClient.toAlertEmail(message);

        assertThat(email.messageId()).isEqualTo("m-1");
        assertThat(email.from()).isEqualTo("Kestrel <noreply@kestrelsamplebank.example>");
        assertThat(email.body()).isEqualTo("INR 349.00 debited from A/c **0002");
        assertThat(email.receivedAt()).isEqualTo(Instant.ofEpochMilli(1772460900000L));
    }
}
