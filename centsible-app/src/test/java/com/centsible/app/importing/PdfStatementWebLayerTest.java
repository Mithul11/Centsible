package com.centsible.app.importing;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.core.importing.ImportService;
import com.centsible.core.importing.ImportService.ConfirmCommand;
import com.centsible.core.importing.ImportService.ConfirmResult;
import com.centsible.core.importing.ImportService.Preview;
import com.centsible.core.importing.PdfPasswordException;
import com.centsible.core.importing.StatementFile;
import com.centsible.core.importing.StatementParsers;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.money.Money;
import com.centsible.core.seed.DemoPdfStatementWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** PDF statement upload: scope, password handling (never echoed or logged), and the PDF/EMAIL confirm source. */
@WebMvcTest(controllers = ImportController.class)
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
@ExtendWith(OutputCaptureExtension.class)
class PdfStatementWebLayerTest {

    private static final String WRONG = "Wrong-Pdf-Pw-Canary-93";

    @Autowired private MockMvc mvc;
    @Autowired private AccessTokenIssuer accessTokenIssuer;
    @MockitoBean private ImportService importService;
    @MockitoBean private StatementParsers parsers;
    @MockitoBean private AccountService accountService;
    @MockitoBean private PersonalAccessTokenService patService;
    @MockitoBean private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    @BeforeEach
    void account() {
        when(accountService.getAccount(eq(userId), eq(accountId))).thenReturn(new AccountView(accountId, "Savings",
                AccountType.BANK, Money.INR, Money.zeroInr(), Instant.parse("2026-03-01T00:00:00Z"), 0));
        when(importService.previewStatement(eq(userId), eq(accountId), any(), isNull()))
                .thenReturn(new Preview("kestrel-pdf", accountId, TransactionSource.PDF, List.of(), List.of()));
    }

    @Test
    void protected_pdf_opens_with_the_password_and_is_previewed_as_pdf() throws Exception {
        mvc.perform(upload(DemoPdfStatementWriter.kestrelProtectedSample(), DemoPdfStatementWriter.KESTREL_SAMPLE_PASSWORD))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("PDF"));

        ArgumentCaptor<StatementFile> file = ArgumentCaptor.forClass(StatementFile.class);
        verify(importService).previewStatement(eq(userId), eq(accountId), file.capture(), isNull());
        assertThat(file.getValue().kind()).isEqualTo(StatementFile.Kind.PDF);
        assertThat(file.getValue().text()).contains("KESTREL SAMPLE BANK");
    }

    @Test
    void wrong_password_is_a_generic_400_that_never_echoes_or_logs_it(CapturedOutput output) throws Exception {
        String body = mvc.perform(upload(DemoPdfStatementWriter.kestrelProtectedSample(), WRONG))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(PdfPasswordException.MESSAGE))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(WRONG);
        assertThat(output.getAll()).doesNotContain(WRONG);
        verifyNoInteractions(importService);
    }

    @Test
    void pdf_content_type_with_non_pdf_bytes_is_refused() throws Exception {
        mvc.perform(multipart("/api/import/statements/preview")
                        .file(new MockMultipartFile("file", "s.pdf", "application/pdf", "Date,Narration\n".getBytes()))
                        .param("accountId", accountId.toString()).header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("The statement file is not a PDF."));
    }

    @Test
    void pdf_preview_needs_import_run() throws Exception {
        when(patService.authenticate("cts_pat_txn")).thenReturn(Optional.of(new PersonalAccessTokenService
                .AuthenticatedToken(userId, UUID.randomUUID(), EnumSet.of(Scope.TXN_WRITE, Scope.TXN_READ))));
        mvc.perform(multipart("/api/import/statements/preview")
                        .file(new MockMultipartFile("file", "a.pdf", "application/pdf", DemoPdfStatementWriter.asterSample()))
                        .param("accountId", accountId.toString()).header(HttpHeaders.AUTHORIZATION, "Bearer cts_pat_txn"))
                .andExpect(status().isForbidden());
    }

    @Test
    void confirm_carries_the_pdf_or_email_source() throws Exception {
        when(importService.confirmStatement(eq(userId), any(), any()))
                .thenReturn(new ConfirmResult(accountId, TransactionSource.EMAIL, List.of()));
        mvc.perform(post("/api/import/statements/confirm").header(HttpHeaders.AUTHORIZATION, session())
                        .header("Idempotency-Key", "k-1").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId":"%s","source":"EMAIL","rows":[{"date":"2026-03-03","amount":"486.00",
                                "direction":"DEBIT","description":"UPI","reference":"UPI600000000001"}]}"""
                                .formatted(accountId)))
                .andExpect(status().isOk());

        ArgumentCaptor<ConfirmCommand> command = ArgumentCaptor.forClass(ConfirmCommand.class);
        verify(importService).confirmStatement(eq(userId), any(), command.capture());
        assertThat(command.getValue().source()).isEqualTo(TransactionSource.EMAIL);
    }

    private org.springframework.test.web.servlet.RequestBuilder upload(byte[] pdf, String password) {
        return multipart("/api/import/statements/preview")
                .file(new MockMultipartFile("file", "k.pdf", "application/pdf", pdf))
                .param("accountId", accountId.toString()).param("password", password)
                .header(HttpHeaders.AUTHORIZATION, session());
    }

    private String session() {
        return "Bearer " + accessTokenIssuer.issueSessionToken(userId).value();
    }
}
