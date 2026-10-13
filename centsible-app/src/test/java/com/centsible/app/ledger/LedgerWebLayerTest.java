package com.centsible.app.ledger;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotencyKeyReusedException;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerCommands.CreateAccount;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.ledger.LedgerCommands.TransactionFilter;
import com.centsible.core.ledger.SplitLine;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Account and transaction endpoints with the production security chain and mocked core services:
 * scopes, the required Idempotency-Key, validation, string amounts and error mapping. Persistence and
 * cross-user isolation against Postgres are covered by LedgerIT.
 */
@WebMvcTest(controllers = {AccountController.class, TransactionController.class})
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
class LedgerWebLayerTest {

    private static final String READ_PAT = "cts_pat_ledger-read-only";
    private static final String BUDGET_PAT = "cts_pat_ledger-budget-only";
    private static final Instant CREATED = Instant.parse("2026-03-10T04:30:00Z");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AccessTokenIssuer accessTokenIssuer;

    @MockitoBean
    private AccountService accountService;

    @MockitoBean
    private TransactionService transactionService;

    @MockitoBean
    private PersonalAccessTokenService patService;

    @MockitoBean
    private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    // ---------------------------------------------------------------- scopes

    @Test
    void unauthenticated_requests_are_rejected() throws Exception {
        mvc.perform(get("/api/accounts")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/transactions")).andExpect(status().isUnauthorized());
    }

    @Test
    void read_scope_can_list_but_not_write() throws Exception {
        givenPat(READ_PAT, EnumSet.of(Scope.TXN_READ));
        when(accountService.listAccounts(userId)).thenReturn(List.of(account("-4500.00")));

        mvc.perform(get("/api/accounts").header(HttpHeaders.AUTHORIZATION, "Bearer " + READ_PAT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].balance").value("-4500.00"));

        mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, "Bearer " + READ_PAT)
                        .header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON).content(expenseJson("10.00")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, "Bearer " + READ_PAT)
                        .header("Idempotency-Key", "k2")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\",\"type\":\"BANK\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(transactionService);
        verify(accountService, never()).createAccount(any(), any(), any());
    }

    @Test
    void token_without_txn_scopes_is_rejected() throws Exception {
        givenPat(BUDGET_PAT, EnumSet.of(Scope.BUDGET_READ));

        mvc.perform(get("/api/transactions").header(HttpHeaders.AUTHORIZATION, "Bearer " + BUDGET_PAT))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/accounts/{id}", accountId).header(HttpHeaders.AUTHORIZATION, "Bearer " + BUDGET_PAT))
                .andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- idempotency

    @Test
    void money_moving_posts_require_an_idempotency_key() throws Exception {
        mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content(expenseJson("10.00")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\",\"type\":\"BANK\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/transactions/{id}/reversal", UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(transactionService);
    }

    @Test
    void malformed_idempotency_key_is_a_bad_request() throws Exception {
        mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .header("Idempotency-Key", "x".repeat(256))
                        .contentType(MediaType.APPLICATION_JSON).content(expenseJson("10.00")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(transactionService);
    }

    @Test
    void record_returns_201_with_string_amounts_and_marks_replays() throws Exception {
        TransactionView view = transaction("1499.5");
        when(transactionService.record(eq(userId), eq(IdempotencyKey.of("k1")), any()))
                .thenReturn(new IdempotentResult<>(view, false))
                .thenReturn(new IdempotentResult<>(view, true));

        mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON).content(expenseJson("1499.50")))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "http://localhost/api/transactions/" + view.id()))
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.amount").value("1499.50"))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.splits[0].amount").value("1000.00"));

        mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON).content(expenseJson("1499.50")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(view.id().toString()));

        ArgumentCaptor<RecordTransaction> command = ArgumentCaptor.forClass(RecordTransaction.class);
        verify(transactionService, org.mockito.Mockito.times(2)).record(eq(userId), any(), command.capture());
        assertThat(command.getValue().amount()).isEqualTo(Money.inr("1499.50"));
        assertThat(command.getValue().splits()).containsExactly(
                new SplitLine(Money.inr("1000"), "Groceries", null),
                new SplitLine(Money.inr("499.5"), "Household", null));
    }

    @Test
    void reused_key_is_422() throws Exception {
        when(transactionService.record(any(), any(), any())).thenThrow(new IdempotencyKeyReusedException());

        mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON).content(expenseJson("10.00")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value(422));
    }

    // ---------------------------------------------------------------- validation

    @Test
    void amounts_with_more_than_four_decimals_or_signs_are_rejected() throws Exception {
        for (String amount : List.of("10.12345", "-10.00", "1e3", "abc", "1234567890123456")) {
            mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                            .header("Idempotency-Key", "k-" + amount)
                            .contentType(MediaType.APPLICATION_JSON).content(expenseJson(amount)))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(transactionService);
    }

    @Test
    void unknown_currency_is_rejected() throws Exception {
        String body = """
                {"kind":"EXPENSE","accountId":"%s","amount":"1.00","currency":"XYZ","date":"2026-03-10"}
                """.formatted(accountId);
        mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Unknown currency: XYZ"));
    }

    @Test
    void create_account_passes_the_opening_balance_as_money() throws Exception {
        when(accountService.createAccount(eq(userId), eq(IdempotencyKey.of("acc-1")), any()))
                .thenReturn(new IdempotentResult<>(account("-4500"), false));

        mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, session())
                        .header("Idempotency-Key", "acc-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Amex\",\"type\":\"CARD\",\"openingBalance\":\"-4500\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.balance").value("-4500.00"))
                .andExpect(jsonPath("$.type").value("CARD"));

        ArgumentCaptor<CreateAccount> command = ArgumentCaptor.forClass(CreateAccount.class);
        verify(accountService).createAccount(eq(userId), any(), command.capture());
        assertThat(command.getValue().openingBalance()).isEqualTo(Money.inr("-4500.00"));
        assertThat(command.getValue().currency()).isEqualTo(Money.INR);
    }

    // ---------------------------------------------------------------- reads and errors

    @Test
    void not_found_is_404_problem_json() throws Exception {
        UUID someoneElses = UUID.randomUUID();
        when(transactionService.get(userId, someoneElses)).thenThrow(new NotFoundException("Transaction"));

        mvc.perform(get("/api/transactions/{id}", someoneElses).header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Transaction not found."));
    }

    @Test
    void conflict_is_409() throws Exception {
        UUID id = UUID.randomUUID();
        when(transactionService.updateDetails(eq(userId), eq(id), any()))
                .thenThrow(new ConflictException("The transaction was changed by another request; reload and try again."));

        mvc.perform(put("/api/transactions/{id}/details", id).header(HttpHeaders.AUTHORIZATION, session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":3}"))
                .andExpect(status().isConflict());
    }

    @Test
    void search_maps_filters_to_money_and_returns_a_stable_page() throws Exception {
        when(transactionService.search(eq(userId), any(), eq(1), eq(5)))
                .thenReturn(new PageImpl<>(List.of(transaction("250")), PageRequest.of(1, 5), 6));

        mvc.perform(get("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .param("from", "2026-03-01").param("to", "2026-03-31")
                        .param("category", "Food").param("accountId", accountId.toString())
                        .param("minAmount", "100").param("maxAmount", "500.5")
                        .param("page", "1").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].amount").value("250.00"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(5))
                .andExpect(jsonPath("$.totalElements").value(6))
                .andExpect(jsonPath("$.totalPages").value(2));

        ArgumentCaptor<TransactionFilter> filter = ArgumentCaptor.forClass(TransactionFilter.class);
        verify(transactionService).search(eq(userId), filter.capture(), anyInt(), anyInt());
        assertThat(filter.getValue()).isEqualTo(new TransactionFilter(LocalDate.of(2026, 3, 1),
                LocalDate.of(2026, 3, 31), "Food", accountId, Money.inr("100.00"), Money.inr("500.50")));
    }

    @Test
    void search_rejects_oversized_pages_and_bad_amounts() throws Exception {
        mvc.perform(get("/api/transactions").header(HttpHeaders.AUTHORIZATION, session()).param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/transactions").header(HttpHeaders.AUTHORIZATION, session()).param("minAmount", "1.00001"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(transactionService);
    }

    // ---------------------------------------------------------------- helpers

    private String session() {
        return "Bearer " + accessTokenIssuer.issueSessionToken(userId).value();
    }

    private void givenPat(String token, Set<Scope> scopes) {
        when(patService.authenticate(token)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), scopes)));
    }

    private String expenseJson(String amount) {
        return """
                {"kind":"EXPENSE","accountId":"%s","amount":"%s","date":"2026-03-10","description":"Big Bazaar",
                 "splits":[{"amount":"1000","category":"Groceries"},{"amount":"499.5","category":"Household"}]}
                """.formatted(accountId, amount);
    }

    private AccountView account(String balance) {
        return new AccountView(accountId, "Amex", AccountType.CARD, Money.INR, Money.inr(balance), CREATED, 0);
    }

    private TransactionView transaction(String amount) {
        return new TransactionView(UUID.randomUUID(), TransactionKind.EXPENSE, accountId, null, Money.inr(amount),
                LocalDate.of(2026, 3, 10), "Big Bazaar", null, List.of(),
                List.of(new SplitLine(Money.inr("1000"), "Groceries", null)), null, null, CREATED, CREATED, 0);
    }
}
