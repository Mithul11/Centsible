package com.centsible.app.deals;

import com.centsible.core.deals.DealSearchException;
import com.centsible.core.deals.DealSearchService;
import com.centsible.core.deals.WatchlistService;
import com.centsible.core.deals.WatchlistService.CheckOutcome;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DealWatchJobTest {

    private final WatchlistService watchlist = mock(WatchlistService.class);
    private final DealSearchService search = mock(DealSearchService.class);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(WatchlistService.class, () -> watchlist)
            .withBean(DealSearchService.class, () -> search)
            .withUserConfiguration(DealWatchJob.class);

    @Test
    void disabledByDefault() {
        runner.run(context -> assertThat(context).doesNotHaveBean(DealWatchJob.class));
        runner.withPropertyValues("centsible.deals.watch.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(DealWatchJob.class));
        runner.withPropertyValues("centsible.deals.watch.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(DealWatchJob.class));
    }

    @Test
    void doesNothingWithoutASearchProvider() {
        when(search.enabled()).thenReturn(false);
        assertThat(new DealWatchJob(watchlist, search).runOnce()).isEmpty();
        verifyNoInteractions(watchlist);
    }

    @Test
    void checksEveryActiveItemAndSurvivesFailures() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        when(search.enabled()).thenReturn(true);
        when(watchlist.activeItemIds()).thenReturn(List.of(a, b, c));
        when(watchlist.check(a)).thenReturn(CheckOutcome.ALERTED);
        when(watchlist.check(b)).thenThrow(new DealSearchException(DealSearchException.FAILED));
        when(watchlist.check(c)).thenReturn(CheckOutcome.CHECKED);

        Map<CheckOutcome, Integer> counts = new DealWatchJob(watchlist, search).runOnce();

        assertThat(counts).containsEntry(CheckOutcome.ALERTED, 1).containsEntry(CheckOutcome.CHECKED, 1);
        verify(watchlist).check(c);
    }
}
