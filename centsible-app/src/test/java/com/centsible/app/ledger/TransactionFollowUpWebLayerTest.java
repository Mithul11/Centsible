package com.centsible.app.ledger;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.core.categorization.CategoryCatalogService;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.LedgerCommands.TransactionFilter;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.ledger.TransactionSource;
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
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Follow-ups on the transaction API: field errors on validation 400s, the transaction source, the uncategorized and
 * {@code q} search filters and the categories endpoint. The SQL behind them runs against Postgres in LedgerIT.
 */
@WebMvcTest(controllers = {TransactionController.class, CategoryController.class})
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
class TransactionFollowUpWebLayerTest {

    private static final String READ_PAT = "cts_pat_followup-read";
    private static final String BUDGET_PAT = "cts_pat_followup-budget";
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
    private CategoryCatalogService categoryCatalog;
    @MockitoBean
    private PersonalAccessTokenService patService;
    @MockitoBean
    private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    // ---------------------------------------------------------------- validation field errors

    @Test
    void body_validation_lists_each_invalid_field_without_echoing_values() throws Exception {
        String secretish = "4111111111111111";
        mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"kind":"EXPENSE","accountId":"%s","amount":"%s.123456","date":"2026-03-10",
                                 "splits":[{"amount":"-1","category":"Food"}]}
                                """.formatted(accountId, secretish)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[0].field").value("amount"))
                .andExpect(jsonPath("$.errors[0].message").value(containsString("decimal string")))
                .andExpect(jsonPath("$.errors[1].field").value("splits[0].amount"))
                .andExpect(content().string(not(containsString(secretish))))
                .andExpect(content().string(not(containsString("rejectedValue"))));
        verifyNoInteractions(transactionService);
    }

    @Test
    void missing_required_fields_are_listed_sorted_by_field() throws Exception {
        mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.contains(
                        "accountId", "amount", "date", "kind")));
    }

    @Test
    void parameter_validation_lists_the_invalid_parameters() throws Exception {
        mvc.perform(get("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .param("size", "101").param("minAmount", "1.00001"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.contains("minAmount", "size")))
                .andExpect(jsonPath("$.errors[1].message").isString())
                .andExpect(content().string(not(containsString("1.00001"))));
        verifyNoInteractions(transactionService);
    }

    // ---------------------------------------------------------------- source

    @Test
    void transactions_carry_their_source() throws Exception {
        TransactionView csv = transaction("250", TransactionSource.CSV);
        TransactionView reversal = transaction("10", null);
        when(transactionService.search(eq(userId), any(), eq(0), eq(20)))
                .thenReturn(new PageImpl<>(List.of(csv, reversal), PageRequest.of(0, 20), 2));
        when(transactionService.get(userId, csv.id())).thenReturn(csv);

        mvc.perform(get("/api/transactions").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].source").value("CSV"))
                .andExpect(jsonPath("$.content[1].source").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get("/api/transactions/" + csv.id()).header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("CSV"));
    }

    // ---------------------------------------------------------------- uncategorized and q

    @Test
    void uncategorized_and_q_reach_the_filter_verbatim() throws Exception {
        when(transactionService.search(eq(userId), any(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        mvc.perform(get("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .param("uncategorized", "true").param("q", "50%_off"))
                .andExpect(status().isOk());

        ArgumentCaptor<TransactionFilter> filter = ArgumentCaptor.forClass(TransactionFilter.class);
        verify(transactionService).search(eq(userId), filter.capture(), anyInt(), anyInt());
        assertThat(filter.getValue().uncategorized()).isTrue();
        // Escaping of % and _ happens in core (see TransactionSourceAndFilterTest and LedgerIT).
        assertThat(filter.getValue().text()).isEqualTo("50%_off");
    }

    @Test
    void without_the_new_parameters_the_filter_is_unchanged() throws Exception {
        when(transactionService.search(eq(userId), any(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));
        mvc.perform(get("/api/transactions").header(HttpHeaders.AUTHORIZATION, session()))
                .andExpect(status().isOk());
        ArgumentCaptor<TransactionFilter> filter = ArgumentCaptor.forClass(TransactionFilter.class);
        verify(transactionService).search(eq(userId), filter.capture(), anyInt(), anyInt());
        assertThat(filter.getValue()).isEqualTo(TransactionFilter.none());
    }

    @Test
    void an_overlong_q_is_a_400_with_a_field_error() throws Exception {
        mvc.perform(get("/api/transactions").header(HttpHeaders.AUTHORIZATION, session())
                        .param("q", "x".repeat(101)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("q"));
        verifyNoInteractions(transactionService);
    }

    // ---------------------------------------------------------------- categories

    @Test
    void categories_are_the_callers_own_and_need_txn_read() throws Exception {
        when(categoryCatalog.categories(userId)).thenReturn(List.of("Food", "Rent"));

        givenPat(READ_PAT, EnumSet.of(Scope.TXN_READ));
        mvc.perform(get("/api/categories").header(HttpHeaders.AUTHORIZATION, "Bearer " + READ_PAT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories[0]").value("Food"))
                .andExpect(jsonPath("$.categories[1]").value("Rent"));
        verify(categoryCatalog).categories(userId);

        givenPat(BUDGET_PAT, EnumSet.of(Scope.BUDGET_READ));
        mvc.perform(get("/api/categories").header(HttpHeaders.AUTHORIZATION, "Bearer " + BUDGET_PAT))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/categories")).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- helpers

    private String session() {
        return "Bearer " + accessTokenIssuer.issueSessionToken(userId).value();
    }

    private void givenPat(String token, Set<Scope> scopes) {
        when(patService.authenticate(token)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), scopes)));
    }

    private TransactionView transaction(String amount, TransactionSource source) {
        return new TransactionView(UUID.randomUUID(), TransactionKind.EXPENSE, accountId, null, Money.inr(amount),
                LocalDate.of(2026, 3, 10), "Big Bazaar", null, List.of(), List.of(), null, null, CREATED, CREATED, 0,
                source);
    }
}
