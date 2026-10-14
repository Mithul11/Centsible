package com.centsible.app.importing;

import com.centsible.app.gmail.FakeGmailClient;
import com.centsible.core.importing.email.EmailImportService;
import com.centsible.core.seed.DemoPdfStatementWriter;
import com.centsible.testsupport.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Email alerts and PDF statements against Postgres: queued only, user-scoped, and deduplicated across sources. */
class EmailAndPdfImportIT extends IntegrationTestBase {

    @Autowired private EmailImportService emailImports;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void email_alerts_are_pending_until_confirmed_and_dedup_against_pdf() throws Exception {
        Session alice = newSession();
        Session bob = newSession();
        String account = createAccount(alice);
        emailImports.ingest(alice.userId(), FakeGmailClient.seedEmails());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_transaction WHERE user_id = ?", Long.class,
                alice.userId())).isZero();

        JsonNode pending = json(mvc.perform(get("/api/import/email/pending").header(HttpHeaders.AUTHORIZATION,
                bearer(alice.accessToken()))).andExpect(status().isOk()).andReturn());
        assertThat(pending).hasSize(9);
        mvc.perform(get("/api/import/email/pending").header(HttpHeaders.AUTHORIZATION, bearer(bob.accessToken())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post("/api/import/email/dismiss").header(HttpHeaders.AUTHORIZATION, bearer(bob.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"" + pending.get(0).get("id").asText() + "\"]}"))
                .andExpect(status().isNotFound());

        JsonNode preview = json(mvc.perform(post("/api/import/email/preview")
                        .header(HttpHeaders.AUTHORIZATION, bearer(alice.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"accountId\":\"" + account + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.preview.source").value("EMAIL")).andReturn());
        assertThat(preview.get("preview").get("rows")).hasSize(7);

        mvc.perform(post("/api/import/statements/confirm").header(HttpHeaders.AUTHORIZATION, bearer(alice.accessToken()))
                        .header("Idempotency-Key", "email-" + UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                        .content(confirmBody(account, "EMAIL", preview.get("preview").get("rows"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.created").value(7));

        mvc.perform(multipart("/api/import/statements/preview")
                        .file(new MockMultipartFile("file", "a.pdf", "application/pdf", DemoPdfStatementWriter.asterSample()))
                        .param("accountId", account).header(HttpHeaders.AUTHORIZATION, bearer(alice.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("PDF"))
                .andExpect(jsonPath("$.rows[?(@.reference=='UPI600000000001')].duplicate").value("DUPLICATE"))
                .andExpect(jsonPath("$.rows[?(@.reference=='ACHDEMO0000010')].duplicate").value("DUPLICATE"));
        assertThat(jdbc.queryForList("SELECT DISTINCT source FROM transaction_origin WHERE user_id = ?", String.class,
                alice.userId())).containsExactly("EMAIL");
    }

    @Test
    void wrong_pdf_password_is_a_generic_400() throws Exception {
        Session alice = newSession();
        String account = createAccount(alice);
        mvc.perform(multipart("/api/import/statements/preview")
                        .file(new MockMultipartFile("file", "k.pdf", "application/pdf",
                                DemoPdfStatementWriter.kestrelProtectedSample()))
                        .param("accountId", account).param("password", "not-the-password")
                        .header(HttpHeaders.AUTHORIZATION, bearer(alice.accessToken())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(com.centsible.core.importing.PdfPasswordException.MESSAGE));
    }

    private String confirmBody(String account, String source, JsonNode rows) {
        ObjectNode body = objectMapper.createObjectNode().put("accountId", account).put("source", source);
        ArrayNode out = body.putArray("rows");
        rows.forEach(row -> out.addObject().put("date", row.get("date").asText()).put("amount", row.get("amount").asText())
                .put("direction", row.get("direction").asText()).put("description", row.get("description").asText())
                .put("reference", row.get("reference").asText()));
        return body.toString();
    }

    private String createAccount(Session session) throws Exception {
        return json(mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Aster Savings\",\"type\":\"BANK\"}"))
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
    }
}
