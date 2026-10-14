package com.centsible.app.gmail;

import com.centsible.app.security.OpaqueTokens;
import com.centsible.app.web.InvalidRequestException;
import com.centsible.core.importing.email.EmailImportService;
import com.centsible.core.importing.email.EmailImportService.IngestSummary;
import com.centsible.core.importing.email.GmailClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** The fake Gmail client drives connect, sync and disconnect. A sync only queues; it never confirms anything. */
@ExtendWith(OutputCaptureExtension.class)
class GmailConnectionServiceTest {

    static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    private final Map<UUID, GmailConnection> rows = new HashMap<>();
    private final GmailConnectionRepository repository = mock(GmailConnectionRepository.class);
    private final EmailImportService emails = mock(EmailImportService.class);
    private final FakeGmailClient fake = new FakeGmailClient();
    private final UUID user = UUID.randomUUID();
    private final Clock clock = Clock.fixed(Instant.parse("2026-04-01T00:00:00Z"), ZoneOffset.UTC);

    @BeforeEach
    void setUp() {
        when(repository.findById(any())).thenAnswer(inv -> Optional.ofNullable(rows.get(inv.<UUID>getArgument(0))));
        when(repository.save(any())).thenAnswer(inv -> {
            GmailConnection c = inv.getArgument(0);
            rows.put(c.getUserId(), c);
            return c;
        });
        org.mockito.Mockito.doAnswer(inv -> rows.remove(inv.<GmailConnection>getArgument(0).getUserId()))
                .when(repository).delete(any());
        when(emails.senderDomains()).thenReturn(List.of("asterdemobank.example", "kestrelsamplebank.example"));
        when(emails.ingest(eq(user), anyList())).thenAnswer(inv -> new IngestSummary(inv.<List<?>>getArgument(1).size(), 0, 0));
    }

    private GmailConnectionService service(boolean enabled) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("gmailClient", fake);
        beans.addBean("cipher", new TokenCipher(KEY));
        GmailProperties properties = new GmailProperties(enabled, "id", "secret", "http://localhost/cb", KEY,
                null, null, Duration.ofDays(60));
        return new GmailConnectionService(repository, emails, beans.getBeanProvider(GmailClient.class),
                beans.getBeanProvider(TokenCipher.class), new OpaqueTokens(), properties, clock);
    }

    private void connect(GmailConnectionService gmail) {
        String url = gmail.startConnect(user);
        gmail.completeConnect(user, FakeGmailClient.CODE, url.substring(url.indexOf("state=") + 6));
    }

    @Test
    void connect_stores_only_ciphertext_and_the_state_is_single_use(CapturedOutput output) {
        GmailConnectionService gmail = service(true);
        String url = gmail.startConnect(user);
        String state = url.substring(url.indexOf("state=") + 6);
        assertThat(url).contains(GmailClient.READONLY_SCOPE);

        assertThatThrownBy(() -> gmail.completeConnect(user, FakeGmailClient.CODE, "forged"))
                .isInstanceOf(InvalidRequestException.class);
        assertThat(gmail.completeConnect(user, FakeGmailClient.CODE, state).connected()).isTrue();
        assertThatThrownBy(() -> gmail.completeConnect(user, FakeGmailClient.CODE, state))
                .isInstanceOf(InvalidRequestException.class);

        byte[] stored = rows.get(user).getRefreshTokenCiphertext();
        assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain(FakeGmailClient.REFRESH_TOKEN);
        assertThat(new TokenCipher(KEY).decrypt(user, stored)).isEqualTo(FakeGmailClient.REFRESH_TOKEN);
        assertThatThrownBy(() -> new TokenCipher(KEY).decrypt(UUID.randomUUID(), stored))
                .hasMessage("Stored token could not be decrypted.");
        assertThat(output.getAll()).doesNotContain(FakeGmailClient.REFRESH_TOKEN).doesNotContain(state);
    }

    @Test
    void sync_queues_new_alerts_only_and_never_confirms() {
        GmailConnectionService gmail = service(true);
        connect(gmail);
        fake.mailbox.addAll(FakeGmailClient.seedEmails());

        IngestSummary first = gmail.sync(user);
        IngestSummary second = gmail.sync(user);

        assertThat(first.queued()).isEqualTo(10);
        assertThat(second.queued()).isZero();
        assertThat(fake.fetchedSince.get(0)).isEqualTo(clock.instant().minus(Duration.ofDays(60)));
        assertThat(fake.fetchedSince.get(1)).isEqualTo(rows.get(user).getLastFetchedAt());
        assertThat(fake.tokensUsed).containsOnly(FakeGmailClient.REFRESH_TOKEN);
        verify(emails, org.mockito.Mockito.times(2)).ingest(eq(user), anyList());
        verify(emails, org.mockito.Mockito.times(2)).senderDomains();
        verifyNoMoreInteractions(emails);
    }

    @Test
    void disconnect_revokes_and_deletes_the_token() {
        GmailConnectionService gmail = service(true);
        connect(gmail);

        gmail.disconnect(user);

        assertThat(fake.revoked).containsExactly(FakeGmailClient.REFRESH_TOKEN);
        assertThat(rows).isEmpty();
        assertThat(gmail.status(user).connected()).isFalse();
    }

    @Test
    void disabled_gmail_refuses_to_connect_or_sync() {
        GmailConnectionService gmail = service(false);
        assertThatThrownBy(() -> gmail.startConnect(user)).isInstanceOf(GmailDisabledException.class);
        assertThatThrownBy(() -> gmail.sync(user)).isInstanceOf(GmailDisabledException.class);
        assertThat(gmail.status(user).enabled()).isFalse();
    }

    @Test
    void cipher_rejects_bad_keys_without_echoing_them() {
        assertThatThrownBy(() -> new TokenCipher("c2hvcnQ=")).hasMessageNotContaining("c2hvcnQ=");
        assertThatThrownBy(() -> new TokenCipher(null)).isInstanceOf(IllegalStateException.class);
    }
}
