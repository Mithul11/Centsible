package com.centsible.core.deals;

/**
 * One raw result as the search API returned it. Untrusted: nothing here is followed, fetched or executed.
 *
 * @param price the API's own price string when it provides one, otherwise null
 */
public record DealSearchHit(String title, String url, String snippet, String price) {
}
