package com.centsible.app.deals;

import com.centsible.app.pat.PersonalAccessTokenAuthenticationProvider;
import com.centsible.app.pat.PersonalAccessTokenService;
import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.ClockConfig;
import com.centsible.app.security.JwtKeyConfig;
import com.centsible.app.security.SecurityConfig;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.core.auth.Scope;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.deals.WatchlistService;
import com.centsible.core.deals.WatchlistService.WatchItemView;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /api/watchlist against the production security chain with a mocked WatchlistService. */
@WebMvcTest(controllers = WatchlistController.class)
@Import({SecurityConfig.class, JwtKeyConfig.class, ClockConfig.class, AccessTokenIssuer.class,
        PersonalAccessTokenAuthenticationProvider.class})
class WatchlistWebLayerTest {

    private static final Instant NOW = Instant.parse("2026-10-14T06:30:00Z");

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private WatchlistService watchlist;
    @MockitoBean
    private PersonalAccessTokenService patService;
    @MockitoBean
    private RateLimiter rateLimiter;

    private final UUID userId = UUID.randomUUID();

    @Test
    void needsAuthenticationAndTheDealsSearchScope() throws Exception {
        mvc.perform(get("/api/watchlist")).andExpect(status().isUnauthorized());
        String noDeals = givenPat(EnumSet.complementOf(EnumSet.of(Scope.DEALS_SEARCH)));
        mvc.perform(get("/api/watchlist").header(HttpHeaders.AUTHORIZATION, noDeals))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/watchlist").header(HttpHeaders.AUTHORIZATION, noDeals)
                .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"air fryer\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/watchlist/" + UUID.randomUUID() + "/deactivate").header(HttpHeaders.AUTHORIZATION,
                noDeals)).andExpect(status().isForbidden());
        verifyNoInteractions(watchlist);
    }

    @Test
    void addsListsAndDeactivatesForTheCaller() throws Exception {
        String token = givenPat(EnumSet.of(Scope.DEALS_SEARCH));
        WatchItemView view = new WatchItemView(UUID.randomUUID(), "air fryer", Money.inr("4999"), null, null, null,
                null, true, NOW);
        when(watchlist.add(eq(userId), eq("air fryer"), any())).thenReturn(view);
        when(watchlist.list(userId)).thenReturn(List.of(view));

        mvc.perform(post("/api/watchlist").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"air fryer\",\"targetPrice\":\"4999\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.query").value("air fryer"))
                .andExpect(jsonPath("$.targetPrice").value("4999.00"));
        verify(watchlist).add(eq(userId), eq("air fryer"),
                org.mockito.ArgumentMatchers.argThat(m -> m.toBigDecimal().compareTo(new java.math.BigDecimal("4999")) == 0));
        mvc.perform(get("/api/watchlist").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].active").value(true));
    }

    @Test
    void anotherUsersItemIs404RejectedQueryIs400AndTheCapIs409() throws Exception {
        String token = givenPat(EnumSet.of(Scope.DEALS_SEARCH));
        UUID foreign = UUID.randomUUID();
        when(watchlist.deactivate(userId, foreign)).thenThrow(new NotFoundException("Watch item"));
        mvc.perform(post("/api/watchlist/" + foreign + "/deactivate").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNotFound());

        when(watchlist.add(eq(userId), eq("TV under 50000"), isNull()))
                .thenThrow(new DomainValidationException("The search query was rejected"));
        mvc.perform(post("/api/watchlist").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"TV under 50000\"}"))
                .andExpect(status().is4xxClientError());

        when(watchlist.add(eq(userId), eq("kettle"), isNull())).thenThrow(new ConflictException("at most 20"));
        mvc.perform(post("/api/watchlist").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"kettle\"}"))
                .andExpect(status().isConflict());

        mvc.perform(post("/api/watchlist").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"kettle\",\"targetPrice\":\"-5\"}"))
                .andExpect(status().isBadRequest());
    }

    private String givenPat(Set<Scope> scopes) {
        String token = "cts_pat_" + UUID.randomUUID();
        when(patService.authenticate(token)).thenReturn(Optional.of(
                new PersonalAccessTokenService.AuthenticatedToken(userId, UUID.randomUUID(), scopes)));
        return "Bearer " + token;
    }
}
