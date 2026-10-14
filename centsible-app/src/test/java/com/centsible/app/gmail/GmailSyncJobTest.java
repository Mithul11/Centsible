package com.centsible.app.gmail;

import com.centsible.core.importing.email.EmailImportService.IngestSummary;
import com.centsible.core.importing.email.GmailClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The scheduled job and the real Gmail client exist only with centsible.gmail.enabled=true. */
class GmailSyncJobTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(GmailConfig.class, GmailSyncJob.class)
            .withBean(GmailConnectionService.class, () -> mock(GmailConnectionService.class))
            .withBean(org.springframework.web.client.RestClient.Builder.class,
                    org.springframework.web.client.RestClient::builder);

    @Test
    void disabled_by_default() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(GmailSyncJob.class);
            assertThat(context).doesNotHaveBean(GmailClient.class);
            assertThat(context).doesNotHaveBean(TokenCipher.class);
        });
    }

    @Test
    void enabled_with_credentials_creates_the_job_and_real_client() {
        runner.withPropertyValues("centsible.gmail.enabled=true", "centsible.gmail.client-id=id",
                        "centsible.gmail.client-secret=secret", "centsible.gmail.redirect-uri=http://localhost/cb",
                        "centsible.gmail.token-encryption-key=" + GmailConnectionServiceTest.KEY)
                .run(context -> {
                    assertThat(context).hasSingleBean(GmailSyncJob.class);
                    assertThat(context.getBean(GmailClient.class)).isInstanceOf(GmailRestClient.class);
                });
    }

    @Test
    void enabled_without_credentials_fails_at_startup() {
        runner.withPropertyValues("centsible.gmail.enabled=true").run(context -> assertThat(context).hasFailed());
    }

    @Test
    void one_users_failure_does_not_stop_the_others() {
        GmailConnectionService gmail = mock(GmailConnectionService.class);
        UUID failing = UUID.randomUUID();
        UUID healthy = UUID.randomUUID();
        when(gmail.connectedUsers()).thenReturn(List.of(failing, healthy));
        when(gmail.sync(failing)).thenThrow(new GmailClient.GmailClientException("Gmail request failed."));
        when(gmail.sync(healthy)).thenReturn(new IngestSummary(2, 0, 0));

        new GmailSyncJob(gmail).run();

        verify(gmail).sync(failing);
        verify(gmail).sync(healthy);
    }
}
