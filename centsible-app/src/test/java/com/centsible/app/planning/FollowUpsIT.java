package com.centsible.app.planning;

import com.centsible.testsupport.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The frontend follow-ups against Postgres (V5): transaction source, the uncategorized and {@code q} filters (with
 * literal % and _), the categories endpoint, plan discard, goal archive and the MAB requirement get/delete, each
 * checked for isolation between users. "Today" is 13 Oct 2026 (India).
 */
class FollowUpsIT extends IntegrationTestBase {

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void fixToday() {
        clock.setInstant(Instant.parse("2026-10-13T06:30:00Z"));
    }

    @Override
    protected Session newSession() throws Exception {
        return newSessionIssuedAtRealTime();
    }

    @Test
    void search_by_text_escapes_wildcards_and_uncategorized_finds_only_unlabelled_rows() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "50000.00");
        String wallet = createAccount(session, "0.00");
        record(session, expense(bank, "100", "Paid 50% off sale", null));
        record(session, expense(bank, "200", "Cash_back adjustment", null));
        record(session, expense(bank, "300", "Swiggy order 5000", null));
        record(session, expense(bank, "400", "Rent October", "Rent"));
        Map<String, Object> split = new java.util.HashMap<>(expense(bank, "500", "Big Bazaar", null));
        split.put("splits", List.of(Map.of("amount", "500", "category", "Groceries")));
        record(session, split);
        record(session, Map.of("kind", "TRANSFER", "accountId", bank, "toAccountId", wallet, "amount", "50",
                "date", "2026-10-03"));

        assertThat(descriptions(search(session, Map.of("q", "50%")))).containsExactly("Paid 50% off sale");
        assertThat(descriptions(search(session, Map.of("q", "_")))).containsExactly("Cash_back adjustment");
        assertThat(descriptions(search(session, Map.of("q", "%")))).containsExactly("Paid 50% off sale");
        assertThat(descriptions(search(session, Map.of("q", "SWIGGY")))).containsExactly("Swiggy order 5000");
        assertThat(descriptions(search(session, Map.of("q", "x' OR '1'='1")))).isEmpty();
        // Not a transfer, not categorised, not split into a category; the opening balances are not expenses either.
        assertThat(descriptions(search(session, Map.of("uncategorized", "true")))).containsExactlyInAnyOrder(
                "Paid 50% off sale", "Cash_back adjustment", "Swiggy order 5000");
        assertThat(descriptions(search(session, Map.of("uncategorized", "true", "q", "cash"))))
                .containsExactly("Cash_back adjustment");

        JsonNode page = search(session, Map.of("q", "rent"));
        assertThat(page.get("content").get(0).get("source").asText()).isEqualTo("MANUAL");

        Session other = newSession();
        assertThat(descriptions(search(other, Map.of("q", "50%")))).isEmpty();
        assertThat(descriptions(search(other, Map.of("uncategorized", "true")))).isEmpty();
    }

    @Test
    void categories_union_transactions_splits_and_rules_and_are_private() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "50000.00");
        record(session, expense(bank, "400", "Rent October", "Rent"));
        record(session, expense(bank, "100", "Lunch", "food"));
        Map<String, Object> split = new java.util.HashMap<>(expense(bank, "500", "Big Bazaar", "Shopping"));
        split.put("splits", List.of(Map.of("amount", "300", "category", "Groceries"),
                Map.of("amount", "200", "category", "Household")));
        record(session, split);
        send(session, post("/api/categorization/rules"), Map.of("matchType", "CONTAINS", "pattern", "zomato",
                "category", "Food")).andExpect(status().isCreated());

        JsonNode categories = json(mvc.perform(get("/api/categories")
                        .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk()).andReturn()).get("categories");
        List<String> names = new ArrayList<>();
        categories.forEach(node -> names.add(node.asText()));
        // "Food" (rule) and "food" (transaction) are one entry, spelled as the rule spells it.
        assertThat(names).containsExactly("Food", "Groceries", "Household", "Rent", "Shopping");

        Session other = newSession();
        mvc.perform(get("/api/categories").header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories.length()").value(0));
    }

    @Test
    void a_draft_is_discarded_kept_and_frozen_while_an_approved_plan_cannot_be_discarded() throws Exception {
        Session session = newSession();
        Map<String, Object> draft = Map.of("month", "2026-11", "lines", List.of(
                Map.of("kind", "INCOME", "category", "Salary", "amount", "100000")));
        String discardId = json(send(session, post("/api/plans"), draft).andExpect(status().isCreated()).andReturn())
                .get("id").asText();
        JsonNode approved = json(send(session, post("/api/plans"), draft).andExpect(status().isCreated()).andReturn());

        Session other = newSession();
        mvc.perform(post("/api/plans/{id}/discard", discardId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/plans/{id}/discard", discardId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISCARDED"));
        // Again: unchanged, still 200.
        mvc.perform(post("/api/plans/{id}/discard", discardId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISCARDED"));
        send(session, post("/api/plans/" + discardId + "/approval"), Map.of("expectedVersion", 1))
                .andExpect(status().isConflict());
        send(session, put("/api/plans/" + discardId), Map.of("expectedVersion", 1, "lines", List.of()))
                .andExpect(status().isConflict());

        // Kept in the database, frozen by the V5 trigger, and never deletable.
        assertThat(jdbc.queryForObject("SELECT status FROM monthly_plan WHERE id = ?::uuid", String.class, discardId))
                .isEqualTo("DISCARDED");
        assertThatThrownBy(() -> jdbc.update("UPDATE monthly_plan SET status = 'DRAFT' WHERE id = ?::uuid", discardId))
                .hasMessageContaining("discarded");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM plan_item WHERE plan_id = ?::uuid", discardId))
                .hasMessageContaining("discarded");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM monthly_plan WHERE id = ?::uuid", discardId))
                .hasMessageContaining("never deleted");

        // Hidden from the default list, shown on request.
        assertThat(ids(json(mvc.perform(get("/api/plans").header(HttpHeaders.AUTHORIZATION,
                bearer(session.accessToken()))).andReturn()))).doesNotContain(discardId);
        assertThat(ids(json(mvc.perform(get("/api/plans").param("includeDiscarded", "true")
                .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))).andReturn()))).contains(discardId);

        String approvedId = approved.get("id").asText();
        send(session, post("/api/plans/" + approvedId + "/approval"), Map.of("expectedVersion",
                approved.get("version").asLong())).andExpect(status().isOk());
        mvc.perform(post("/api/plans/{id}/discard", approvedId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isConflict());
    }

    @Test
    void an_archived_goal_no_longer_reduces_safe_to_spend() throws Exception {
        Session session = newSession();
        createAccount(session, "31000.00");
        String goalId = json(send(session, post("/api/goals"), Map.of("name", "Trip", "targetAmount", "12000",
                "targetDate", "2026-12-31")).andExpect(status().isCreated()).andReturn()).get("id").asText();

        // 12,000 over Oct..Dec (3 months) = 4,000 held back this month.
        JsonNode before = safeToSpend(session);
        assertThat(new BigDecimal(before.get("savingsGoal").asText())).isEqualByComparingTo("4000");

        Session other = newSession();
        mvc.perform(post("/api/goals/{id}/archive", goalId).header(HttpHeaders.AUTHORIZATION,
                bearer(other.accessToken()))).andExpect(status().isNotFound());

        mvc.perform(post("/api/goals/{id}/archive", goalId).header(HttpHeaders.AUTHORIZATION,
                        bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));

        JsonNode after = safeToSpend(session);
        assertThat(new BigDecimal(after.get("savingsGoal").asText())).isEqualByComparingTo("0");
        assertThat(new BigDecimal(after.get("spendableThisMonth").asText()))
                .isEqualByComparingTo(new BigDecimal(before.get("spendableThisMonth").asText()).add(new BigDecimal("4000")));

        assertThat(ids(json(mvc.perform(get("/api/goals").header(HttpHeaders.AUTHORIZATION,
                bearer(session.accessToken()))).andReturn()))).doesNotContain(goalId);
        assertThat(ids(json(mvc.perform(get("/api/goals").param("includeArchived", "true")
                .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))).andReturn()))).contains(goalId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM savings_goal WHERE id = ?::uuid AND archived_at IS NOT NULL",
                Integer.class, goalId)).isEqualTo(1);
    }

    @Test
    void the_mab_requirement_can_be_read_and_removed_by_its_owner_only() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "20000.00");
        String path = "/api/accounts/" + bank + "/mab-requirement";
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isNotFound());
        send(session, put(path), Map.of("requiredMab", "10000")).andExpect(status().isOk());

        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requiredMab").value("10000.00"));

        Session other = newSession();
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isNotFound());
        mvc.perform(delete(path).header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_mab_requirement WHERE account_id = ?::uuid",
                Integer.class, bank)).isEqualTo(1);

        mvc.perform(delete(path).header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isNoContent());
        mvc.perform(delete(path).header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isNoContent());
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isNotFound());
        // The ledger is untouched: the balance is still derived from the opening entry.
        mvc.perform(get("/api/accounts/{id}", bank).header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value("20000.00"));
    }

    // ------------------------------------------------------------------ helpers

    private static Map<String, Object> expense(String account, String amount, String description, String category) {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("kind", "EXPENSE", "accountId", account,
                "amount", amount, "date", "2026-10-05", "description", description));
        if (category != null) {
            body.put("category", category);
        }
        return body;
    }

    private JsonNode search(Session session, Map<String, String> params) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/transactions")
                .header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()));
        params.forEach(request::param);
        return json(mvc.perform(request).andExpect(status().isOk()).andReturn());
    }

    private static List<String> descriptions(JsonNode page) {
        List<String> result = new ArrayList<>();
        page.get("content").forEach(node -> result.add(node.get("description").asText()));
        return result;
    }

    private static List<String> ids(JsonNode array) {
        List<String> result = new ArrayList<>();
        array.forEach(node -> result.add(node.get("id").asText()));
        return result;
    }

    private JsonNode safeToSpend(Session session) throws Exception {
        return json(mvc.perform(get("/api/safe-to-spend").header(HttpHeaders.AUTHORIZATION,
                bearer(session.accessToken()))).andExpect(status().isOk()).andReturn());
    }

    private String createAccount(Session session, String openingBalance) throws Exception {
        Map<String, Object> body = Map.of("name", "Bank", "type", "BANK", "openingBalance", openingBalance,
                "openingDate", "2026-09-01");
        return json(sendWithKey(session, post("/api/accounts"), UUID.randomUUID().toString(), body)
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
    }

    private void record(Session session, Map<String, Object> body) throws Exception {
        sendWithKey(session, post("/api/transactions"), UUID.randomUUID().toString(), body)
                .andExpect(status().isCreated());
    }

    private ResultActions send(Session session, MockHttpServletRequestBuilder request, Object body) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions sendWithKey(Session session, MockHttpServletRequestBuilder request, String key,
                                      Object body) throws Exception {
        return send(session, request.header("Idempotency-Key", key), body);
    }
}
