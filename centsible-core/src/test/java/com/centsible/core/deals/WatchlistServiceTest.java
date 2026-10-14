package com.centsible.core.deals;

import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.deals.WatchlistService.CheckOutcome;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.centsible.core.deals.DealSearchServiceTest.NOW;
import static com.centsible.core.deals.DealSearchServiceTest.hit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WatchlistServiceTest {

    final UUID user = UUID.randomUUID();
    final WatchItemRepository items = mock(WatchItemRepository.class);
    final DealAlertRepository alerts = mock(DealAlertRepository.class);
    final DealSearchServiceTest.StubClient client = new DealSearchServiceTest.StubClient(List.of());
    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final WatchlistService service = new WatchlistService(items, alerts, new DealSearchService(client, clock), clock);

    @Test
    void addSanitisesTheQueryAndCapsActiveItems() {
        when(items.save(any())).thenAnswer(i -> i.getArgument(0));
        assertThat(service.add(user, "  air   fryer ", Money.inr("4999")))
                .satisfies(v -> {
                    assertThat(v.query()).isEqualTo("air fryer");
                    assertThat(v.targetPrice().toBigDecimal()).isEqualByComparingTo("4999");
                    assertThat(v.active()).isTrue();
                });
        assertThatThrownBy(() -> service.add(user, "air fryer for my 9876543210", null))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.add(user, "air fryer", Money.inr("-1")))
                .isInstanceOf(DomainValidationException.class);

        when(items.countByUserIdAndActiveTrue(user)).thenReturn((long) WatchlistService.MAX_ACTIVE_ITEMS);
        assertThatThrownBy(() -> service.add(user, "air fryer", null)).isInstanceOf(ConflictException.class);
    }

    @Test
    void anotherUsersItemIsNotFound() {
        when(items.findByIdAndUserId(any(), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.deactivate(user, UUID.randomUUID())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void checkRecordsTheLowestParseablePriceAndAlertsOnADrop() {
        WatchItem item = new WatchItem(UUID.randomUUID(), user, DealQuery.of("air fryer"), null, NOW);
        when(items.findById(item.getId())).thenReturn(Optional.of(item));
        client.hits = List.of(hit("https://a.in/1", "₹5,499"), hit("https://b.in/1", "garbage"),
                hit("https://c.in/1", "Rs. 5,199"));

        assertThat(service.check(item.getId())).isEqualTo(CheckOutcome.CHECKED);
        assertThat(item.getLastSeenPrice()).isEqualByComparingTo("5199");
        assertThat(item.getLastSeenStore()).isEqualTo("c.in");
        assertThat(item.getLastCheckedAt()).isEqualTo(NOW);
        verify(alerts, never()).save(any());

        client.hits = List.of(hit("https://a.in/1", "from ₹4,999"));
        assertThat(service.check(item.getId())).isEqualTo(CheckOutcome.ALERTED);
        ArgumentCaptor<DealAlert> alert = ArgumentCaptor.forClass(DealAlert.class);
        verify(alerts).save(alert.capture());
        assertThat(alert.getValue().getReason()).isEqualTo(DealAlert.Reason.PRICE_DROP);
        assertThat(alert.getValue().getPrice()).isEqualByComparingTo("4999");
        assertThat(alert.getValue().getPreviousPrice()).isEqualByComparingTo("5199");
        assertThat(alert.getValue().getUserId()).isEqualTo(user);
        assertThat(alert.getValue().getUrl()).isEqualTo("https://a.in/1");
    }

    @Test
    void noParseablePriceOnlyMarksTheItemChecked() {
        WatchItem item = new WatchItem(UUID.randomUUID(), user, DealQuery.of("air fryer"), null, NOW);
        when(items.findById(item.getId())).thenReturn(Optional.of(item));
        client.hits = List.of(hit("https://a.in/1", "garbage"));
        assertThat(service.check(item.getId())).isEqualTo(CheckOutcome.NO_PRICE);
        assertThat(item.getLastSeenPrice()).isNull();
        assertThat(item.getLastCheckedAt()).isEqualTo(NOW);
        item.deactivate(NOW);
        assertThat(service.check(item.getId())).isEqualTo(CheckOutcome.SKIPPED);
    }

    @Test
    void alertReasons() {
        BigDecimal target = new BigDecimal("5000");
        assertThat(WatchlistService.alertReason(bd("4999"), null, target)).isEqualTo(DealAlert.Reason.BELOW_TARGET);
        assertThat(WatchlistService.alertReason(bd("4999"), bd("5000"), target)).isEqualTo(DealAlert.Reason.BELOW_TARGET);
        assertThat(WatchlistService.alertReason(bd("4999"), bd("4999.0000"), target)).isNull();
        assertThat(WatchlistService.alertReason(bd("4800"), bd("4999"), target)).isEqualTo(DealAlert.Reason.BELOW_TARGET);
        assertThat(WatchlistService.alertReason(bd("5100"), bd("5200"), target)).isEqualTo(DealAlert.Reason.PRICE_DROP);
        assertThat(WatchlistService.alertReason(bd("5000"), null, target)).isNull();
        assertThat(WatchlistService.alertReason(bd("5300"), bd("5200"), null)).isNull();
        assertThat(WatchlistService.alertReason(bd("5100"), null, null)).isNull();
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }
}
