package com.centsible.core.deals;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** The offers found for one query at {@code checkedAt}, at most {@link DealSearchService#MAX_OFFERS}. */
public record DealSearchResult(DealQuery query, Instant checkedAt, List<DealOffer> offers) {

    public DealSearchResult {
        offers = List.copyOf(offers);
    }

    /** The offer with the lowest parseable price, if any. */
    public Optional<DealOffer> cheapest() {
        return offers.stream().filter(o -> o.priceValue() != null)
                .min(Comparator.comparing(DealOffer::priceValue, BigDecimal::compareTo)
                        .thenComparing(DealOffer::url));
    }
}
