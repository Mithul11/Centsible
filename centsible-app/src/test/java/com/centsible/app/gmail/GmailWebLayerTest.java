package com.centsible.app.gmail;

import com.centsible.app.importing.EmailImportController;
import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.importing.ImportService.Preview;
import com.centsible.core.importing.email.BankAlert;
import com.centsible.core.importing.email.EmailImportService;
import com.centsible.core.importing.email.EmailImportService.EmailPreview;
import com.centsible.core.importing.email.PendingEmailImport;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Gmail connection is session-only; pending email imports need import:run and are always the caller's own. */
@WebMvcTest(controllers = {GmailController.class, EmailImportController.class})
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
class GmailWebLayerTest {

    private static final String ALL_SCOPES_PAT = "cts_pat_all";
    private static final String TXN_PAT = "cts_pat_txn";

    @Autowired private MockMvc mvc;
    @Autowired private AccessTokenIssuer accessTokenIssuer;
    @MockitoBean private GmailConnectionService gmail;
    @MockitoBean private EmailImportService emails;
    @MockitoBean private PersonalAccessTokenService patService;
    @MockitoBean private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    @Test
    void connect_and_disconnect_are_session_only_even_for_a_pat_with_every_scope() throws Exception {
        givenPat(ALL_SCOPES_PAT, EnumSet.allOf(Scope.class));
        mvc.perform(post("/api/gmail/connect").header(HttpHeaders.AUTHORIZATION, "Bearer " + ALL_SCOPES_PAT))
                .andExpect(status().isForbidden());
        mvc.perform(json(post("/api/gmail/connect/callback"), "{\"code\":\"c\",\"state\":\"s\"}")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ALL_SCOPES_PAT))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/gmail/connection").header(HttpHeaders.AUTHORIZATION, "Bearer " + ALL_SCOPES_PAT))
                .andExpect(status().isForbidden());
        verifyNoInteractions(gmail);

        when(gmail.startConnect(userId)).thenReturn("https://accounts.google.com/o/oauth2/v2/auth?state=x");
        mvc.perform(post("/api/gmail/connect").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorizationUrl").value("https://accounts.google.com/o/oauth2/v2/auth?state=x"));
        mvc.perform(delete("/api/gmail/connection").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isNoContent());
        verify(gmail).disconnect(userId);
    }

    @Test
    void status_sync_and_pending_imports_need_import_run() throws Exception {
        givenPat(TXN_PAT, EnumSet.of(Scope.TXN_READ, Scope.TXN_WRITE));
        for (MockHttpServletRequestBuilder request : List.of(get("/api/gmail/status"), post("/api/gmail/sync"),
                get("/api/import/email/pending"))) {
            mvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + TXN_PAT)).andExpect(status().isForbidden());
        }
        mvc.perform(json(post("/api/import/email/preview"), "{\"accountId\":\"%s\"}".formatted(accountId))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TXN_PAT)).andExpect(status().isForbidden());
        verifyNoInteractions(gmail, emails);
    }

    @Test
    void disabled_gmail_is_a_503() throws Exception {
        when(gmail.startConnect(userId)).thenThrow(new GmailDisabledException());
        mvc.perform(post("/api/gmail/connect").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Gmail import is not enabled on this server."));
    }

    @Test
    void pending_preview_and_dismiss_are_scoped_to_the_caller() throws Exception {
        PendingEmailImport item = mock(PendingEmailImport.class);
        when(item.getId()).thenReturn(UUID.randomUUID());
        when(item.toAlert()).thenReturn(new BankAlert("aster", BankAlert.AlertKind.EMI_DEBIT, LocalDate.of(2026, 3, 10),
                Money.inr("12450.00"), "EMI DEBIT - LOAN XX7788", "ACHDEMO0000010", "0001", Set.of()));
        when(emails.pending(userId)).thenReturn(List.of(item));
        when(emails.preview(eq(userId), eq(accountId), isNull())).thenReturn(new EmailPreview(
                new Preview("bank-alert-email", accountId, TransactionSource.EMAIL, List.of(), List.of()), List.of()));
        UUID foreign = UUID.randomUUID();
        when(emails.dismiss(eq(userId), any())).thenThrow(new NotFoundException("Pending email import"));

        mvc.perform(get("/api/import/email/pending").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].kind").value("EMI_DEBIT"))
                .andExpect(jsonPath("$[0].amount").value("12450.00"))
                .andExpect(jsonPath("$[0].direction").value("DEBIT"))
                .andExpect(jsonPath("$[0].accountLast4").value("0001"));
        mvc.perform(json(post("/api/import/email/preview"), "{\"accountId\":\"%s\"}".formatted(accountId))
                        .header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preview.source").value("EMAIL"));
        mvc.perform(json(post("/api/import/email/dismiss"), "{\"ids\":[\"%s\"]}".formatted(foreign))
                        .header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isNotFound());
        verify(emails).dismiss(userId, List.of(foreign));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String session() {
        return "Bearer " + accessTokenIssuer.issueSessionToken(userId).value();
    }

    private void givenPat(String token, Set<Scope> scopes) {
        when(patService.authenticate(token)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), scopes)));
    }
}
