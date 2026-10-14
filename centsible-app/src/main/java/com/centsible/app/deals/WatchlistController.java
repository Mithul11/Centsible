package com.centsible.app.deals;

import com.centsible.app.ledger.LedgerDtos;
import com.centsible.app.security.CurrentUser;
import com.centsible.core.deals.DealQuery;
import com.centsible.core.deals.WatchlistService;
import com.centsible.core.deals.WatchlistService.DealAlertView;
import com.centsible.core.deals.WatchlistService.WatchItemView;
import com.centsible.core.money.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * The deals watchlist ({@code deals:search}). Queries pass the same allow-list as the deals tool (no personal data,
 * prices or budgets). At most 20 active items per user; another user's item is a 404. Alerts are in-app only.
 */
@RestController
@RequestMapping("/api/watchlist")
public class WatchlistController {

    public record AddWatchItemRequest(@NotBlank @Size(max = DealQuery.MAX_LENGTH) String query,
                                      @Pattern(regexp = LedgerDtos.AMOUNT_PATTERN,
                                              message = "must be a positive decimal string") String targetPrice) {
    }

    public record WatchItemResponse(UUID id, String query, String targetPrice, String lastSeenPrice,
                                    String lastSeenStore, String lastSeenUrl, String lastCheckedAt, boolean active,
                                    String createdAt) {
        static WatchItemResponse from(WatchItemView v) {
            return new WatchItemResponse(v.id(), v.query(), text(v.targetPrice()), text(v.lastSeenPrice()),
                    v.lastSeenStore(), v.lastSeenUrl(), v.lastCheckedAt() == null ? null : v.lastCheckedAt().toString(),
                    v.active(), v.createdAt().toString());
        }
    }

    public record DealAlertResponse(UUID id, UUID watchItemId, String reason, String price, String previousPrice,
                                    String targetPrice, String store, String url, String createdAt) {
        static DealAlertResponse from(DealAlertView a) {
            return new DealAlertResponse(a.id(), a.watchItemId(), a.reason().name(), text(a.price()),
                    text(a.previousPrice()), text(a.targetPrice()), a.store(), a.url(), a.createdAt().toString());
        }
    }

    private final WatchlistService watchlist;

    public WatchlistController(WatchlistService watchlist) {
        this.watchlist = watchlist;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_deals:search')")
    public List<WatchItemResponse> list(Authentication authentication) {
        return watchlist.list(CurrentUser.id(authentication)).stream().map(WatchItemResponse::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCOPE_deals:search')")
    public WatchItemResponse add(@Valid @RequestBody AddWatchItemRequest request, Authentication authentication) {
        Money target = request.targetPrice() == null ? null : LedgerDtos.money(request.targetPrice(), Money.INR);
        return WatchItemResponse.from(watchlist.add(CurrentUser.id(authentication), request.query(), target));
    }

    @PostMapping("/{id}/deactivate")
    @PreAuthorize("hasAuthority('SCOPE_deals:search')")
    public WatchItemResponse deactivate(@PathVariable UUID id, Authentication authentication) {
        return WatchItemResponse.from(watchlist.deactivate(CurrentUser.id(authentication), id));
    }

    /** The newest 50 price-drop alerts. */
    @GetMapping("/alerts")
    @PreAuthorize("hasAuthority('SCOPE_deals:search')")
    public List<DealAlertResponse> alerts(Authentication authentication) {
        return watchlist.alerts(CurrentUser.id(authentication)).stream().map(DealAlertResponse::from).toList();
    }

    private static String text(Money money) {
        return money == null ? null : money.toPlainString();
    }
}
