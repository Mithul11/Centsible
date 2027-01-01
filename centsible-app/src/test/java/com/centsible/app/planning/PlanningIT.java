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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Budgets, goals, loans, MAB, safe-to-spend and plans end to end against Postgres: derived numbers, idempotent
 * retries, database guarantees on stored schedules and approved plans, and isolation between users.
 * "Today" is fixed at 13 Oct 2026 (India).
 */
class PlanningIT extends IntegrationTestBase {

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
    void budget_progress_counts_live_expenses_and_splits_and_is_private() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "50000.00");
        record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "6000", "date", "2026-10-02",
                "category", "Groceries")).andExpect(status().isCreated());
        record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "3000", "date", "2026-10-05",
                "category", "Shopping", "splits", List.of(Map.of("amount", "2000", "category", "groceries"),
                        Map.of("amount", "1000", "category", "Household")))).andExpect(status().isCreated());
        String reversed = json(record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "999",
                "date", "2026-10-06", "category", "Groceries")).andReturn()).get("id").asText();
        mvc.perform(post("/api/transactions/{id}/reversal", reversed).header(HttpHeaders.AUTHORIZATION,
                        bearer(session.accessToken())).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isCreated());

        String budgetId = json(send(session, post("/api/budgets"), Map.of("category", "Groceries", "month", "2026-10",
                "amount", "10000")).andExpect(status().isCreated()).andReturn()).get("id").asText();

        // 6,000 + 2,000 (split) = 8,000 of 10,000; the reversed 999 does not count.
        mvc.perform(get("/api/budgets").param("month", "2026-10").header(HttpHeaders.AUTHORIZATION,
                        bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].spent").value("8000.00"))
                .andExpect(jsonPath("$[0].percentUsed").value("80.00"))
                .andExpect(jsonPath("$[0].alert").value("NEAR_LIMIT"));

        send(session, post("/api/budgets"), Map.of("category", "groceries", "month", "2026-10", "amount", "1"))
                .andExpect(status().isConflict());

        Session other = newSession();
        mvc.perform(get("/api/budgets/{id}", budgetId).header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isNotFound());
        send(other, put("/api/budgets/" + budgetId), Map.of("expectedVersion", 0, "amount", "1"))
                .andExpect(status().isNotFound());
    }

    @Test
    void loan_schedule_is_stored_idempotently_and_matched_against_debits() throws Exception {
        Session session = newSession();
        String bank = createAccount(session, "100000.00");
        Map<String, Object> body = Map.of("name", "Car loan", "principal", "500000", "annualRatePercent", "9",
                "tenureMonths", 60, "firstDueDate", "2026-09-05", "accountId", bank);
        String key = UUID.randomUUID().toString();
        JsonNode created = json(sendWithKey(session, post("/api/loans"), key, body)
                .andExpect(status().isCreated()).andReturn());
        assertThat(created.get("emi").asText()).isEqualTo("10379.18");
        String loanId = created.get("id").asText();

        sendWithKey(session, post("/api/loans"), key, body)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(loanId));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM loan WHERE user_id = ?", Integer.class, session.userId()))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT SUM(principal) FROM loan_instalment WHERE loan_id = ?::uuid",
                BigDecimal.class, loanId)).isEqualByComparingTo("500000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM loan_instalment WHERE loan_id = ?::uuid",
                Integer.class, loanId)).isEqualTo(60);
        assertThatThrownBy(() -> jdbc.update("UPDATE loan_instalment SET interest = 0 WHERE loan_id = ?::uuid",
                loanId)).hasMessageContaining("never change");

        // September's EMI was debited (bank rounded to the rupee); October's (due 5 Oct) was not: missed after grace.
        record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "10379", "date", "2026-09-06",
                "description", "NACH CAR LOAN EMI")).andExpect(status().isCreated());
        mvc.perform(get("/api/loans/{id}/status", loanId).header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instalments[0].status").value("PAID"))
                .andExpect(jsonPath("$.instalments[1].status").value("MISSED"))
                .andExpect(jsonPath("$.instalments[2].status").value("UPCOMING"))
                .andExpect(jsonPath("$.warnings.length()").value(1))
                .andExpect(jsonPath("$.scheduledOutstanding").value("486691.92"));

        send(session, post("/api/loans/" + loanId + "/prepayment-simulations"),
                Map.of("amount", "100000", "afterInstalment", 12))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interestSaved").value("36716.23"))
                .andExpect(jsonPath("$.monthsSaved").value(13));

        Session other = newSession();
        mvc.perform(get("/api/loans/{id}/schedule", loanId).header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isNotFound());
        // Another user's account cannot be the EMI account.
        sendWithKey(other, post("/api/loans"), UUID.randomUUID().toString(), body).andExpect(status().isNotFound());
    }

    @Test
    void mab_status_and_safe_to_spend_from_the_ledger() throws Exception {
        Session session = newSession();
        // Opening balance dated 1 Sep, so every October day carries 20,000 forward until the 10th.
        String bank = createAccount(session, "20000.00");
        record(session, Map.of("kind", "EXPENSE", "accountId", bank, "amount", "15000", "date", "2026-10-10"))
                .andExpect(status().isCreated());
        send(session, put("/api/accounts/" + bank + "/mab-requirement"), Map.of("requiredMab", "10000"))
                .andExpect(status().isOk());

        // Closed days 1..12: 20,000 x 9 + 5,000 x 3 = 195,000. required = (10,000 x 31 - 195,000) / 19 = 6,052.6316
        mvc.perform(get("/api/accounts/{id}/mab", bank).header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sumOfClosingBalancesSoFar").value("195000.00"))
                .andExpect(jsonPath("$.daysRemaining").value(19))
                .andExpect(jsonPath("$.requiredDailyBalance").value("6052.6316"))
                .andExpect(jsonPath("$.status").value("AT_RISK"));

        // 5,000 - 6,052.6316 = -1,052.6316 over 19 days = -55.4017 per day, flagged.
        mvc.perform(get("/api/safe-to-spend").header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableBalance").value("5000.00"))
                .andExpect(jsonPath("$.mabReserve").value("6052.6316"))
                .andExpect(jsonPath("$.perDay").value("-55.4017"))
                .andExpect(jsonPath("$.shortfall").value(true));

        Session other = newSession();
        mvc.perform(get("/api/accounts/{id}/mab", bank).header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isNotFound());
    }

    @Test
    void goal_contributions_are_idempotent_and_append_only() throws Exception {
        Session session = newSession();
        String goalId = json(send(session, post("/api/goals"), Map.of("name", "Emergency fund",
                "targetAmount", "120000", "targetDate", "2027-03-31")).andExpect(status().isCreated()).andReturn())
                .get("id").asText();
        String key = UUID.randomUUID().toString();
        sendWithKey(session, post("/api/goals/" + goalId + "/contributions"), key, Map.of("amount", "5000"))
                .andExpect(status().isCreated());
        sendWithKey(session, post("/api/goals/" + goalId + "/contributions"), key, Map.of("amount", "5000"))
                .andExpect(header().string("Idempotent-Replayed", "true"));

        // 1,20,000 / 6 months (Oct..Mar) = 20,000; 5,000 already this month -> 15,000 still to save.
        mvc.perform(get("/api/goals/{id}", goalId).header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken())))
                .andExpect(jsonPath("$.saved").value("5000.00"))
                .andExpect(jsonPath("$.monthsRemaining").value(6))
                .andExpect(jsonPath("$.requiredMonthly").value("20000.00"))
                .andExpect(jsonPath("$.stillToSaveThisMonth").value("15000.00"));
        assertThatThrownBy(() -> jdbc.update("DELETE FROM goal_contribution WHERE goal_id = ?::uuid", goalId))
                .hasMessageContaining("append-only");

        Session other = newSession();
        sendWithKey(other, post("/api/goals/" + goalId + "/contributions"), UUID.randomUUID().toString(),
                Map.of("amount", "1")).andExpect(status().isNotFound());
    }

    @Test
    void plans_start_as_drafts_and_approval_is_final() throws Exception {
        Session session = newSession();
        Map<String, Object> draft = Map.of("month", "2026-11", "lines", List.of(
                Map.of("kind", "INCOME", "category", "Salary", "amount", "100000"),
                Map.of("kind", "EXPENSE", "category", "Rent", "amount", "25000")));
        JsonNode first = json(send(session, post("/api/plans"), draft).andExpect(status().isCreated()).andReturn());
        assertThat(first.get("status").asText()).isEqualTo("DRAFT");
        JsonNode second = json(send(session, post("/api/plans"), draft).andExpect(status().isCreated()).andReturn());

        send(session, post("/api/plans/" + first.get("id").asText() + "/approval"), Map.of("expectedVersion",
                first.get("version").asLong()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        send(session, post("/api/plans/" + second.get("id").asText() + "/approval"), Map.of("expectedVersion",
                second.get("version").asLong())).andExpect(status().isConflict());
        send(session, put("/api/plans/" + first.get("id").asText()), Map.of("expectedVersion", 1, "lines", List.of()))
                .andExpect(status().isConflict());
        assertThatThrownBy(() -> jdbc.update("DELETE FROM plan_item WHERE plan_id = ?::uuid",
                first.get("id").asText())).hasMessageContaining("approved");

        Session other = newSession();
        mvc.perform(get("/api/plans/{id}", first.get("id").asText()).header(HttpHeaders.AUTHORIZATION,
                bearer(other.accessToken()))).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ helpers

    private String createAccount(Session session, String openingBalance) throws Exception {
        Map<String, Object> body = Map.of("name", "Bank", "type", "BANK", "openingBalance", openingBalance,
                "openingDate", "2026-09-01");
        return json(sendWithKey(session, post("/api/accounts"), UUID.randomUUID().toString(), body)
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
    }

    private ResultActions record(Session session, Map<String, Object> body) throws Exception {
        return sendWithKey(session, post("/api/transactions"), UUID.randomUUID().toString(), body);
    }

    private ResultActions send(Session session,
                               org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                               Object body) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions sendWithKey(Session session,
                                      org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                                      String key, Object body) throws Exception {
        return send(session, request.header("Idempotency-Key", key), body);
    }
}
