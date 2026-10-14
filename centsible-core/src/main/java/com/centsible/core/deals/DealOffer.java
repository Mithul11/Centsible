package com.centsible.core.deals;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A cleaned search result.
 *
 * @param store      the link's domain, e.g. {@code amazon.in}
 * @param url        https only, tracking parameters removed
 * @param price      the price text exactly as the API or the result snippet gave it, or null; never computed
 * @param priceValue {@code price} parsed by {@link PriceParser}, or null when it cannot be parsed safely
 * @param checkedAt  when the search ran (UTC)
 */
public record DealOffer(String store, String title, String url, String snippet, String price, BigDecimal priceValue,
                        Instant checkedAt) {
}
