package com.centsible.app.gmail;

import com.centsible.core.importing.email.AlertEmail;
import com.centsible.core.importing.email.EmlReader;
import com.centsible.core.importing.email.GmailClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** In-memory {@link GmailClient} serving the synthetic alerts in {@code seed/emails}. No network. */
public class FakeGmailClient implements GmailClient {

    public static final String REFRESH_TOKEN = "fake-refresh-token-Canary-5531";
    public static final String CODE = "fake-auth-code";

    public final List<AlertEmail> mailbox = new ArrayList<>();
    public final List<String> revoked = new ArrayList<>();
    public final List<Instant> fetchedSince = new ArrayList<>();
    public final List<String> tokensUsed = new ArrayList<>();
    public RuntimeException failure;

    public static List<AlertEmail> seedEmails() {
        Path dir = Path.of("..", "seed", "emails");
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.toString().endsWith(".eml")).sorted().map(FakeGmailClient::read).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static AlertEmail read(Path path) {
        try {
            return EmlReader.read(Files.readAllBytes(path));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String authorizationUrl(String state) {
        return "https://accounts.example/auth?scope=" + READONLY_SCOPE + "&state=" + state;
    }

    @Override
    public String exchangeCode(String code) {
        if (!CODE.equals(code)) {
            throw new GmailClientException("Gmail authorization failed.");
        }
        return REFRESH_TOKEN;
    }

    @Override
    public List<AlertEmail> fetchAlerts(String refreshToken, List<String> senderDomains, Instant since, int max) {
        if (failure != null) {
            throw failure;
        }
        tokensUsed.add(refreshToken);
        fetchedSince.add(since);
        return mailbox.stream().filter(e -> e.receivedAt().isAfter(since)).limit(max).toList();
    }

    @Override
    public void revoke(String refreshToken) {
        revoked.add(refreshToken);
    }
}
