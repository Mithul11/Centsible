package com.centsible.app.importing;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.core.categorization.CategoryCorrectionService;
import com.centsible.core.categorization.CategoryRuleService;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotencyKeyReusedException;
import com.centsible.core.importing.ImportLimits;
import com.centsible.core.importing.ImportService;
import com.centsible.core.importing.ImportService.ConfirmCommand;
import com.centsible.core.importing.ImportService.ConfirmResult;
import com.centsible.core.importing.ImportService.ConfirmStatus;
import com.centsible.core.importing.ImportService.ConfirmedRow;
import com.centsible.core.importing.StatementParsers;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Edge cases of the import endpoints not covered by {@link ImportWebLayerTest}: another user's account, a reused
 * Idempotency-Key, amount-string boundaries, length and size caps, and scope checks on every write endpoint.
 * Error responses are checked for the RFC 7807 contract.
 */
@WebMvcTest(controllers = {ImportController.class, CategorizationController.class})
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
class ImportWebLayerEdgeCaseTest {

    private static final String IMPORT_ONLY_PAT = "cts_pat_edge-import-only";
    private static final String TXN_WRITE_PAT = "cts_pat_edge-txn-write";
    private static final String CSV = "Date,Narration,Chq/Ref Number,Amount (INR),Dr/Cr,Closing Balance\n";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AccessTokenIssuer accessTokenIssuer;

    @MockitoBean
    private ImportService importService;

    @MockitoBean
    private StatementParsers parsers;

    @MockitoBean
    private AccountService accountService;

    @MockitoBean
    private CategoryRuleService ruleService;

    @MockitoBean
    private CategoryCorrectionService correctionService;

    @MockitoBean
    private PersonalAccessTokenService patService;

    @MockitoBean
    private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();
    private final UUID someoneElsesAccount = UUID.randomUUID();

    @BeforeEach
    void accounts() {
        when(accountService.getAccount(eq(userId), eq(accountId))).thenReturn(new AccountView(accountId, "Savings",
                AccountType.BANK, Money.INR, Money.zeroInr(), Instant.parse("2026-03-01T00:00:00Z"), 0));
        when(accountService.getAccount(eq(userId), eq(someoneElsesAccount))).thenThrow(new NotFoundException("Account"));
    }

    // ---------------------------------------------------------------- another user's account

    @Test
    void confirming_into_an_account_the_caller_does_not_own_is_a_404_problem_and_calls_nothing() throws Exception {
        expectProblem(confirmStatement("k-1", statementJson(someoneElsesAccount, "10.00")), 404);
        expectProblem(confirmEntries("k-2", entriesJson(someoneElsesAccount, "MANUAL", "10.00")), 404);
        expectProblem(mvc.perform(post("/api/import/manual/preview").header(HttpHeaders.AUTHORIZATION, session())
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"accountId":"%s","rows":[{"date":"2026-03-02","amount":"10.00","direction":"DEBIT",
                         "description":"x"}]}""".formatted(someoneElsesAccount))), 404);

        verifyNoInteractions(importService);
    }

    // ---------------------------------------------------------------- idempotency

    @Test
    void a_reused_idempotency_key_with_a_different_body_is_a_422_problem() throws Exception {
        when(importService.confirmStatement(eq(userId), eq(IdempotencyKey.of("batch-1")), any()))
                .thenThrow(new IdempotencyKeyReusedException());

        expectProblem(confirmStatement("batch-1", statementJson(accountId, "11.00")), 422);
    }

    @Test
    void a_blank_idempotency_key_is_a_400_problem() throws Exception {
        expectProblem(confirmStatement("   ", statementJson(accountId, "10.00")), 400);
        verifyNoInteractions(importService);
    }

    // ---------------------------------------------------------------- amount strings

    @Test
    void the_largest_amount_below_the_cap_passes_through_exactly() throws Exception {
        when(importService.confirmStatement(eq(userId), any(), any())).thenReturn(new ConfirmResult(accountId,
                TransactionSource.CSV, List.of(new ConfirmedRow(0, ConfirmStatus.CREATED, UUID.randomUUID()))));

        confirmStatement("big", statementJson(accountId, "999999999999.99")).andExpect(status().isOk());
        confirmStatement("half", statementJson(accountId, "60.5")).andExpect(status().isOk());

        ArgumentCaptor<ConfirmCommand> command = ArgumentCaptor.forClass(ConfirmCommand.class);
        verify(importService, org.mockito.Mockito.times(2)).confirmStatement(eq(userId), any(), command.capture());
        assertThat(command.getAllValues().get(0).rows().get(0).amount().toBigDecimal())
                .isEqualByComparingTo(new BigDecimal("999999999999.99"));
        assertThat(command.getAllValues().get(1).rows().get(0).amount().toBigDecimal())
                .isEqualByComparingTo(new BigDecimal("60.50"));
    }

    @Test
    void amount_strings_outside_the_contract_are_400_problems() throws Exception {
        for (String bad : List.of("1000000000000", "1,000.00", "₹60", " 60", "60 ", "0.00", "0", "-0.01", "60.001",
                "1e2", "NaN", "")) {
            expectProblem(confirmStatement("k", statementJson(accountId, bad)), 400);
            expectProblem(confirmEntries("k", entriesJson(accountId, "MANUAL", bad)), 400);
        }
        verifyNoInteractions(importService);
    }

    // ---------------------------------------------------------------- caps

    @Test
    void chat_text_over_the_limit_is_a_400_problem_before_parsing() throws Exception {
        String text = "spent 60 on " + "a".repeat(ImportLimits.MAX_CHAT_LENGTH);

        expectProblem(mvc.perform(post("/api/import/chat/preview").header(HttpHeaders.AUTHORIZATION, session())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\":\"%s\",\"text\":\"%s\"}".formatted(accountId, text))), 400);
        verifyNoInteractions(importService);
    }

    @Test
    void an_upload_over_the_byte_cap_is_a_400_problem_before_parsing() throws Exception {
        byte[] big = new byte[ImportLimits.MAX_FILE_BYTES + 1];
        Arrays.fill(big, (byte) 'a');

        expectProblem(mvc.perform(multipart("/api/import/statements/preview")
                        .file(new MockMultipartFile("file", "big.csv", "text/csv", big))
                        .param("accountId", accountId.toString()).header(HttpHeaders.AUTHORIZATION, session())), 400)
                .andExpect(jsonPath("$.detail").value("The statement file is larger than 1024 KiB."));
        verifyNoInteractions(importService);
    }

    /**
     * BUG: {@code @Size(max = 40)} on the {@code format} request parameter is enforced by the class-level
     * {@code @Validated} method interceptor, which throws {@code jakarta.validation.ConstraintViolationException}.
     * {@code ApiExceptionHandler} has no handler for it, so the request fails with a 500 instead of a 400
     * {@code application/problem+json}. (MockMvc rethrows it as a ServletException.)
     */
    @Test
    void an_overlong_format_parameter_is_a_400_problem() throws Exception {
        expectProblem(mvc.perform(multipart("/api/import/statements/preview")
                .file(new MockMultipartFile("file", "s.csv", "text/csv", CSV.getBytes(StandardCharsets.UTF_8)))
                .param("accountId", accountId.toString())
                .param("format", "f".repeat(41))
                .header(HttpHeaders.AUTHORIZATION, session())), 400);
        verifyNoInteractions(importService);
    }

    @Test
    void an_unknown_entries_source_is_a_400_problem() throws Exception {
        expectProblem(confirmEntries("k", entriesJson(accountId, "TELEPATHY", "10.00")), 400);
        verifyNoInteractions(importService);
    }

    // ---------------------------------------------------------------- scopes and authentication

    @Test
    void every_entry_write_needs_txn_write_and_every_statement_write_needs_import_run() throws Exception {
        givenPat(IMPORT_ONLY_PAT, EnumSet.of(Scope.IMPORT_RUN));
        mvc.perform(post("/api/import/entries/confirm").header(HttpHeaders.AUTHORIZATION, "Bearer " + IMPORT_ONLY_PAT)
                        .header("Idempotency-Key", "k").contentType(MediaType.APPLICATION_JSON)
                        .content(entriesJson(accountId, "MANUAL", "10.00")))
                .andExpect(status().isForbidden());
        // A valid body: @Valid runs before @PreAuthorize, so an invalid one would be a 400 even without the scope.
        mvc.perform(post("/api/import/manual/preview").header(HttpHeaders.AUTHORIZATION, "Bearer " + IMPORT_ONLY_PAT)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"accountId":"%s","rows":[{"date":"2026-03-02","amount":"10.00","direction":"DEBIT",
                                 "description":"x"}]}""".formatted(accountId)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/categorization/rules").header(HttpHeaders.AUTHORIZATION, "Bearer " + IMPORT_ONLY_PAT)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"pattern\":\"swiggy\",\"category\":\"Food\"}"))
                .andExpect(status().isForbidden());

        givenPat(TXN_WRITE_PAT, EnumSet.of(Scope.TXN_WRITE, Scope.TXN_READ, Scope.BUDGET_WRITE));
        mvc.perform(post("/api/import/statements/confirm").header(HttpHeaders.AUTHORIZATION, "Bearer " + TXN_WRITE_PAT)
                        .header("Idempotency-Key", "k").contentType(MediaType.APPLICATION_JSON)
                        .content(statementJson(accountId, "10.00")))
                .andExpect(status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/import/formats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TXN_WRITE_PAT))
                .andExpect(status().isForbidden());

        verifyNoInteractions(importService, ruleService);
    }

    @Test
    void a_malformed_or_unknown_token_on_confirm_is_a_401() throws Exception {
        for (String token : List.of("Bearer not-a-jwt", "Bearer cts_pat_unknown", "Basic Zm9vOmJhcg==")) {
            mvc.perform(post("/api/import/statements/confirm").header(HttpHeaders.AUTHORIZATION, token)
                            .header("Idempotency-Key", "k").contentType(MediaType.APPLICATION_JSON)
                            .content(statementJson(accountId, "10.00")))
                    .andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(importService);
    }

    // ---------------------------------------------------------------- helpers

    private ResultActions expectProblem(ResultActions actions, int status) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status));
    }

    private ResultActions confirmStatement(String key, String body) throws Exception {
        return mvc.perform(post("/api/import/statements/confirm").header(HttpHeaders.AUTHORIZATION, session())
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions confirmEntries(String key, String body) throws Exception {
        return mvc.perform(post("/api/import/entries/confirm").header(HttpHeaders.AUTHORIZATION, session())
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String statementJson(UUID account, String amount) {
        return """
                {"accountId":"%s","rows":[{"date":"2026-03-02","amount":"%s","direction":"DEBIT",
                 "description":"UPI-DEMO STORE","reference":"700000000001"}]}
                """.formatted(account, amount);
    }

    private static String entriesJson(UUID account, String source, String amount) {
        return """
                {"accountId":"%s","source":"%s","rows":[{"date":"2026-03-02","amount":"%s","direction":"DEBIT",
                 "description":"chai","reference":null}]}
                """.formatted(account, source, amount);
    }

    private String session() {
        return "Bearer " + accessTokenIssuer.issueSessionToken(userId).value();
    }

    private void givenPat(String token, Set<Scope> scopes) {
        when(patService.authenticate(token)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), scopes)));
    }
}
