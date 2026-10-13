package com.centsible.app.ledger;

import com.centsible.testsupport.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Accounts and the ledger end to end against Postgres: derived balances, idempotent retries, reversals,
 * search, the database-level ledger guarantees, and isolation between users.
 */
class LedgerIT extends IntegrationTestBase {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void balances_are_derived_from_opening_balance_expenses_and_transfers() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "HDFC", "BANK", "10000.00");
        String wallet = createAccount(session, "Paytm", "WALLET", null);

        record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "1499.50", "date", "2026-03-05",
                "category", "Groceries")).andExpect(status().isCreated());
        record(session, Map.of("kind", "INCOME", "accountId", bank, "amount", "50000", "date", "2026-03-01"))
                .andExpect(status().isCreated());
        record(session, Map.of("kind", "TRANSFER", "accountId", bank, "toAccountId", wallet, "amount", "2000.25",
                "date", "2026-03-06")).andExpect(status().isCreated());

        // 10000.00 - 1499.50 + 50000.00 - 2000.25 = 56500.25
        getAccount(session, bank).andExpect(status().isOk()).andExpect(jsonPath("$.balance").value("56500.25"));
        getAccount(session, wallet).andExpect(jsonPath("$.balance").value("2000.25"));
        mvc.perform(get("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[?(@.id == '%s')].balance", bank).value(hasItem("56500.25")))
                .andExpect(jsonPath("$[?(@.id == '%s')].balance", wallet).value(hasItem("2000.25")));

        // Every transaction's entries sum to zero, and the user's whole ledger nets to zero.
        BigDecimal ledgerTotal = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM ledger_entry WHERE user_id = ?", BigDecimal.class,
                session.userId());
        assertThat(ledgerTotal).isEqualByComparingTo("0");
        Integer unbalanced = jdbc.queryForObject("""
                SELECT COUNT(*) FROM (SELECT transaction_id FROM ledger_entry WHERE user_id = ?
                GROUP BY transaction_id HAVING SUM(amount) <> 0) t""", Integer.class, session.userId());
        assertThat(unbalanced).isZero();
    }

    @Test
    void balance_as_of_a_date_uses_entries_up_to_that_day() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "HDFC", "BANK", null);
        record(session, Map.of("kind", "INCOME", "accountId", bank, "amount", "100", "date", "2026-02-28"));
        record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "30", "date", "2026-03-01"));

        mvc.perform(get("/api/accounts/{id}", bank).param("asOf", "2026-02-28")
                        .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(jsonPath("$.balance").value("100.00"));
        getAccount(session, bank).andExpect(jsonPath("$.balance").value("70.00"));
    }

    @Test
    void retried_post_returns_the_original_and_never_duplicates() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "HDFC", "BANK", null);
        Map<String, Object> body = Map.of("kind", "EXPENSE", "accountId", bank, "amount", "250.00",
                "date", "2026-03-05");

        JsonNode first = json(recordWithKey(session, "retry-1", body).andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed")).andReturn());
        JsonNode retry = json(recordWithKey(session, "retry-1", body).andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true")).andReturn());

        assertThat(retry).isEqualTo(first);
        assertThat(countTransactions(session.userId())).isEqualTo(1);
        getAccount(session, bank).andExpect(jsonPath("$.balance").value("-250.00"));

        // Same key, different content: refused, nothing written.
        recordWithKey(session, "retry-1", Map.of("kind", "EXPENSE", "accountId", bank, "amount", "251.00",
                "date", "2026-03-05")).andExpect(status().isUnprocessableEntity());
        assertThat(countTransactions(session.userId())).isEqualTo(1);
    }

    @Test
    void concurrent_retries_with_one_key_create_exactly_one_transaction() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "HDFC", "BANK", null);
        Map<String, Object> body = Map.of("kind", "EXPENSE", "accountId", bank, "amount", "75.00",
                "date", "2026-03-05");
        int attempts = 6;
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<MvcResult>> results = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return recordWithKey(session, "concurrent-key", body).andReturn();
                }));
            }
            start.countDown();
            Set<String> ids = new HashSet<>();
            for (Future<MvcResult> result : results) {
                MvcResult response = result.get(30, TimeUnit.SECONDS);
                assertThat(response.getResponse().getStatus()).isEqualTo(201);
                ids.add(json(response).get("id").asText());
            }
            assertThat(ids).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(countTransactions(session.userId())).isEqualTo(1);
        getAccount(session, bank).andExpect(jsonPath("$.balance").value("-75.00"));
    }

    @Test
    void retried_account_creation_posts_the_opening_balance_once() throws Exception {
        Session session = newSession();
        Map<String, Object> body = Map.of("name", "Cash", "type", "CASH", "openingBalance", "500.00");

        JsonNode first = json(postAccount(session, "acc-key", body).andExpect(status().isCreated()).andReturn());
        JsonNode retry = json(postAccount(session, "acc-key", body).andExpect(status().isCreated()).andReturn());

        assertThat(retry.get("id")).isEqualTo(first.get("id"));
        getAccount(session, first.get("id").asText()).andExpect(jsonPath("$.balance").value("500.00"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account WHERE user_id = ? AND type <> 'EXTERNAL'",
                Integer.class, session.userId())).isEqualTo(1);
    }

    @Test
    void reversal_restores_the_balance_and_cannot_be_repeated() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "HDFC", "BANK", "1000.00");
        String txn = json(record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "1234.56",
                "date", "2026-03-05")).andReturn()).get("id").asText();
        getAccount(session, bank).andExpect(jsonPath("$.balance").value("-234.56"));

        JsonNode reversal = json(reverse(session, txn, "rev-1").andExpect(status().isCreated()).andReturn());
        assertThat(reversal.get("reversesTransactionId").asText()).isEqualTo(txn);
        reverse(session, txn, "rev-1").andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        getAccount(session, bank).andExpect(jsonPath("$.balance").value("1000.00"));

        reverse(session, txn, "rev-2").andExpect(status().isConflict());
        reverse(session, reversal.get("id").asText(), "rev-3").andExpect(status().isConflict());
        mvc.perform(get("/api/transactions/{id}", txn).header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(jsonPath("$.reversedByTransactionId").value(reversal.get("id").asText()))
                .andExpect(jsonPath("$.amount").value("1234.56"));
    }

    @Test
    void splits_must_sum_to_the_amount_and_details_are_editable_with_version() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "HDFC", "BANK", null);
        record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "1000.00", "date", "2026-03-05",
                "splits", List.of(Map.of("amount", "700", "category", "Groceries"),
                        Map.of("amount", "299.99", "category", "Household"))))
                .andExpect(status().isBadRequest());

        JsonNode txn = json(record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "1000.00",
                "date", "2026-03-05", "tags", List.of("Monthly"),
                "splits", List.of(Map.of("amount", "700", "category", "Groceries"),
                        Map.of("amount", "300.0", "category", "Household"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.splits[0].amount").value("700.00"))
                .andExpect(jsonPath("$.tags[0]").value("monthly"))
                .andReturn());
        String id = txn.get("id").asText();
        long version = txn.get("version").asLong();
        // The create response is exactly what a later read returns (including the version).
        JsonNode reread = json(mvc.perform(get("/api/transactions/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))).andReturn());
        assertThat(reread).isEqualTo(txn);

        updateDetails(session, id, Map.of("version", version, "category", "Shopping", "tags", List.of("a", "b"),
                "splits", List.of(Map.of("amount", "400", "category", "Groceries"),
                        Map.of("amount", "600", "category", "Clothes"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("Shopping"))
                .andExpect(jsonPath("$.splits", hasSize(2)))
                .andExpect(jsonPath("$.version").value(version + 1));

        // Stale version.
        updateDetails(session, id, Map.of("version", version, "category", "Other")).andExpect(status().isConflict());
        // Amount is untouched by detail edits.
        getAccount(session, bank).andExpect(jsonPath("$.balance").value("-1000.00"));
    }

    @Test
    void search_filters_by_date_category_account_and_amount_with_paging() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "HDFC", "BANK", null);
        String cash = createAccount(session, "Cash", "CASH", null);
        record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "100", "date", "2026-03-01", "category", "Food"));
        record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "200", "date", "2026-03-02", "category", "Travel"));
        record(session, Map.of("kind", "EXPENSE", "accountId", cash, "amount", "300", "date", "2026-03-03", "category", "food"));
        record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "400", "date", "2026-04-01",
                "splits", List.of(Map.of("amount", "150", "category", "Food"), Map.of("amount", "250", "category", "Fuel"))));

        search(session, Map.of("category", "FOOD")).andExpect(jsonPath("$.totalElements").value(3));
        search(session, Map.of("from", "2026-03-02", "to", "2026-03-31")).andExpect(jsonPath("$.totalElements").value(2));
        search(session, Map.of("accountId", cash)).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].amount").value("300.00"));
        search(session, Map.of("minAmount", "200", "maxAmount", "300.00")).andExpect(jsonPath("$.totalElements").value(2));
        search(session, Map.of("size", "3", "page", "0"))
                .andExpect(jsonPath("$.content", hasSize(3)))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content[0].date").value("2026-04-01"));
        search(session, Map.of("size", "3", "page", "1")).andExpect(jsonPath("$.content", hasSize(1)));
    }

    @Test
    void another_users_accounts_and_transactions_are_404_and_invisible() throws Exception {
        Session alice = newSession();
        Session bob = newSession();
        String aliceBank = createAccount(alice, "Alice bank", "BANK", "5000.00");
        String aliceTxn = json(record(alice, Map.of("kind", "EXPENSE", "accountId", aliceBank, "amount", "10",
                "date", "2026-03-05")).andReturn()).get("id").asText();
        String bobBank = createAccount(bob, "Bob bank", "BANK", null);

        getAccount(bob, aliceBank).andExpect(status().isNotFound());
        mvc.perform(get("/api/transactions/{id}", aliceTxn).header(HttpHeaders.AUTHORIZATION, bearer(bob.accessToken())))
                .andExpect(status().isNotFound());
        reverse(bob, aliceTxn, "bob-rev").andExpect(status().isNotFound());
        updateDetails(bob, aliceTxn, Map.of("version", 0, "category", "Hacked")).andExpect(status().isNotFound());
        record(bob, Map.of("kind", "EXPENSE", "accountId", aliceBank, "amount", "1", "date", "2026-03-05"))
                .andExpect(status().isNotFound());
        record(bob, Map.of("kind", "TRANSFER", "accountId", bobBank, "toAccountId", aliceBank, "amount", "1",
                "date", "2026-03-05")).andExpect(status().isNotFound());

        mvc.perform(get("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(bob.accessToken())))
                .andExpect(jsonPath("$", hasSize(1)));
        search(bob, Map.of("accountId", aliceBank)).andExpect(jsonPath("$.totalElements").value(0));
        search(bob, Map.of()).andExpect(jsonPath("$.totalElements").value(0));

        // Alice's money did not move.
        getAccount(alice, aliceBank).andExpect(jsonPath("$.balance").value("4990.00"));
        // The same idempotency key used by another user is independent.
        recordWithKey(alice, "shared-key", Map.of("kind", "EXPENSE", "accountId", aliceBank, "amount", "1",
                "date", "2026-03-05")).andExpect(status().isCreated());
        recordWithKey(bob, "shared-key", Map.of("kind", "EXPENSE", "accountId", bobBank, "amount", "1",
                "date", "2026-03-05")).andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
    }

    @Test
    void pat_scopes_are_enforced() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "HDFC", "BANK", null);
        String readOnly = createPat(session.accessToken(), List.of("txn:read"), 30).get("token").asText();

        mvc.perform(get("/api/accounts/{id}", bank).header(HttpHeaders.AUTHORIZATION, bearer(readOnly)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, bearer(readOnly))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("kind", "EXPENSE", "accountId", bank,
                                "amount", "1", "date", "2026-03-05"))))
                .andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- database-level guarantees

    @Test
    void ledger_entries_cannot_be_updated_or_deleted() throws Exception {
        Session session = newSession();
        createAccount(session, "HDFC", "BANK", "100.00");

        assertThatThrownBy(() -> jdbc.update("UPDATE ledger_entry SET amount = amount * 2 WHERE user_id = ?",
                session.userId())).rootCause().hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM ledger_entry WHERE user_id = ?", session.userId()))
                .rootCause().hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM ledger_transaction WHERE user_id = ?", session.userId()))
                .rootCause().hasMessageContaining("never deleted");
        assertThatThrownBy(() -> jdbc.update("UPDATE ledger_transaction SET amount = 1 WHERE user_id = ?",
                session.userId())).rootCause().hasMessageContaining("cannot change");
    }

    @Test
    void unbalanced_entries_are_rejected_at_commit() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "HDFC", "BANK", "100.00");
        UUID txnId = jdbc.queryForObject("SELECT id FROM ledger_transaction WHERE user_id = ?", UUID.class,
                session.userId());

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> jdbc.update("""
                        INSERT INTO ledger_entry (id, user_id, transaction_id, account_id, amount, currency, entry_date, created_at)
                        VALUES (?, ?, ?, ?, 0.01, 'INR', ?, ?)""",
                UUID.randomUUID(), session.userId(), txnId, UUID.fromString(bank),
                Date.valueOf(LocalDate.of(2026, 3, 1)), Timestamp.from(Instant.now()))))
                .rootCause().hasMessageContaining("not zero");
        getAccount(session, bank).andExpect(jsonPath("$.balance").value("100.00"));
    }

    @Test
    void entries_cannot_point_at_another_users_account() throws Exception {
        Session alice = newSession();
        Session bob = newSession();
        createAccount(alice, "Alice", "BANK", "100.00");
        String bobBank = createAccount(bob, "Bob", "BANK", null);
        UUID aliceTxn = jdbc.queryForObject("SELECT id FROM ledger_transaction WHERE user_id = ?", UUID.class,
                alice.userId());

        assertThatThrownBy(() -> jdbc.update("""
                        INSERT INTO ledger_entry (id, user_id, transaction_id, account_id, amount, currency, entry_date, created_at)
                        VALUES (?, ?, ?, ?, 1, 'INR', ?, ?)""",
                UUID.randomUUID(), alice.userId(), aliceTxn, UUID.fromString(bobBank),
                Date.valueOf(LocalDate.of(2026, 3, 1)), Timestamp.from(Instant.now())))
                .rootCause().hasMessageContaining("fk_ledger_entry_account");
    }

    // ---------------------------------------------------------------- helpers

    private String createAccount(Session session, String name, String type, String openingBalance) throws Exception {
        Map<String, Object> body = openingBalance == null
                ? Map.of("name", name, "type", type)
                : Map.of("name", name, "type", type, "openingBalance", openingBalance, "openingDate", "2026-02-01");
        return json(postAccount(session, UUID.randomUUID().toString(), body).andExpect(status().isCreated()).andReturn())
                .get("id").asText();
    }

    private ResultActions postAccount(Session session, String key, Map<String, Object> body) throws Exception {
        return mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions getAccount(Session session, String accountId) throws Exception {
        return mvc.perform(get("/api/accounts/{id}", accountId)
                .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())));
    }

    private ResultActions record(Session session, Map<String, Object> body) throws Exception {
        return recordWithKey(session, UUID.randomUUID().toString(), body);
    }

    private ResultActions recordWithKey(Session session, String key, Map<String, Object> body) throws Exception {
        return mvc.perform(post("/api/transactions").header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions reverse(Session session, String transactionId, String key) throws Exception {
        return mvc.perform(post("/api/transactions/{id}/reversal", transactionId)
                .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))
                .header("Idempotency-Key", key));
    }

    private ResultActions updateDetails(Session session, String transactionId, Map<String, Object> body)
            throws Exception {
        return mvc.perform(put("/api/transactions/{id}/details", transactionId)
                .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions search(Session session, Map<String, String> params) throws Exception {
        var request = get("/api/transactions").header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()));
        params.forEach(request::param);
        return mvc.perform(request).andExpect(status().isOk());
    }

    private int countTransactions(UUID userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ledger_transaction WHERE user_id = ?", Integer.class, userId);
    }
}
