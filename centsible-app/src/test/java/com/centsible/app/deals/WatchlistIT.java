package com.centsible.app.deals;

import com.centsible.testsupport.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The watchlist against Postgres (V9): isolation between users, the 20-item cap and deactivation. */
class WatchlistIT extends IntegrationTestBase {

    @Test
    void itemsArePrivateCappedAndDeactivatedNotDeleted() throws Exception {
        Session owner = newSession();
        Session other = newSession();
        JsonNode first = json(add(owner, "{\"query\":\"air fryer\",\"targetPrice\":\"4999.50\"}")
                .andExpect(status().isCreated()).andReturn());
        String id = first.get("id").asText();
        assertThat(first.get("targetPrice").asText()).isEqualTo("4999.50");

        add(owner, "{\"query\":\"TV under 50000\"}").andExpect(status().isBadRequest());
        assertThat(json(mvc.perform(get("/api/watchlist").header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken())))
                .andExpect(status().isOk()).andReturn())).isEmpty();
        mvc.perform(post("/api/watchlist/" + id + "/deactivate")
                .header(HttpHeaders.AUTHORIZATION, bearer(other.accessToken()))).andExpect(status().isNotFound());

        for (int i = 1; i < 20; i++) {
            add(owner, "{\"query\":\"kettle model " + i + "\"}").andExpect(status().isCreated());
        }
        add(owner, "{\"query\":\"toaster\"}").andExpect(status().isConflict());
        mvc.perform(post("/api/watchlist/" + id + "/deactivate")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner.accessToken())))
                .andExpect(status().isOk());
        add(owner, "{\"query\":\"toaster\"}").andExpect(status().isCreated());
        assertThat(json(mvc.perform(get("/api/watchlist").header(HttpHeaders.AUTHORIZATION, bearer(owner.accessToken())))
                .andReturn())).hasSize(21);
    }

    private ResultActions add(Session session, String body) throws Exception {
        return mvc.perform(post("/api/watchlist").header(HttpHeaders.AUTHORIZATION, bearer(session.accessToken()))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
