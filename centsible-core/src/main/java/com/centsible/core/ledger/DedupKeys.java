package com.centsible.core.ledger;

import com.centsible.core.idempotency.RequestFingerprint;
import com.centsible.core.money.Money;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * The cross-source dedup key: SHA-256 over (account, date, signed amount, currency, reference).
 *
 * <p>Normalisation makes the same bank transaction hash identically whichever source reports it: the amount is
 * taken at {@link Money#SCALE} (so 60, 60.0 and 60.0000 match) and signed (a debit and a same-day refund with
 * the same reference stay distinct), and the reference is stripped and upper-cased. Without a reference there
 * is no key: see {@link #hash}.
 */
public final class DedupKeys {

    public static final int MAX_REFERENCE_LENGTH = 100;

    private DedupKeys() {
    }

    /** Stripped, upper-cased reference; null when blank. Longer than 100 characters is rejected. */
    public static String normalizeReference(String reference) {
        if (reference == null) {
            return null;
        }
        String trimmed = reference.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_REFERENCE_LENGTH) {
            throw new com.centsible.core.common.DomainValidationException(
                    "Reference must be at most " + MAX_REFERENCE_LENGTH + " characters.");
        }
        return trimmed.toUpperCase(Locale.ROOT);
    }

    /**
     * @param signedAmount negative for money leaving the account, positive for money arriving
     * @return the hex hash, or null when there is no reference (such rows are never auto-deduplicated)
     */
    public static String hash(UUID accountId, LocalDate date, Money signedAmount, String reference) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(signedAmount, "signedAmount");
        String normalized = normalizeReference(reference);
        if (normalized == null) {
            return null;
        }
        return RequestFingerprint.of("dedup-v1", accountId, date,
                signedAmount.toBigDecimal().setScale(Money.SCALE, java.math.RoundingMode.UNNECESSARY).toPlainString(),
                signedAmount.currency().getCurrencyCode(), normalized);
    }
}
