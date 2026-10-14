package com.centsible.core.deals;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Cleans links from search results before they are shown: https only, no user-info, default port only, no fragment,
 * and tracking/affiliate query parameters removed. Anything that does not parse is dropped, never "fixed".
 */
public final class DealUrls {

    public static final int MAX_URL_LENGTH = 500;

    private static final Set<String> TRACKING = Set.of("gclid", "gbraid", "wbraid", "fbclid", "msclkid", "dclid",
            "yclid", "igshid", "mc_cid", "mc_eid", "ref", "ref_", "refid", "ref_src", "tag", "affid", "aff_id",
            "affiliate", "affiliate_id", "aff_source", "srsltid", "spm", "trk", "trkid", "clickid", "click_id",
            "_ga", "_gl", "campaign", "src", "source", "linkcode", "creative", "creativeasin", "ascsubtag");
    private static final Pattern TRACKING_PREFIX = Pattern.compile("(utm_|pf_rd_|pd_rd_|_hs|hsa_).*");
    private static final Pattern HOST = Pattern.compile("[a-z0-9.-]{1,253}");

    private DealUrls() {
    }

    /** The cleaned https URL, or empty when the link is not an acceptable https URL. */
    public static Optional<String> normalise(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 2 * MAX_URL_LENGTH) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = new URI(raw.strip());
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        String host = uri.getHost() == null ? null : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || !HOST.matcher(host).matches()
                || !host.contains(".") || uri.getRawUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)) {
            return Optional.empty();
        }
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        String query = cleanQuery(uri.getRawQuery());
        String url = "https://" + host + path + (query.isEmpty() ? "" : "?" + query);
        return url.length() > MAX_URL_LENGTH ? Optional.empty() : Optional.of(url);
    }

    /** The store shown to the user: the link's host without {@code www.} or {@code m.}. */
    public static String storeOf(String normalisedUrl) {
        String host = URI.create(normalisedUrl).getHost();
        if (host.startsWith("www.")) {
            return host.substring(4);
        }
        return host.startsWith("m.") ? host.substring(2) : host;
    }

    private static String cleanQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return "";
        }
        List<String> kept = new ArrayList<>();
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = (eq < 0 ? pair : pair.substring(0, eq)).toLowerCase(Locale.ROOT);
            if (!TRACKING.contains(key) && !TRACKING_PREFIX.matcher(key).matches()) {
                kept.add(pair);
            }
        }
        return String.join("&", kept);
    }
}
