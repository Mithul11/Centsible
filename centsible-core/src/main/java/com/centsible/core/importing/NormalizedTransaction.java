package com.centsible.core.importing;

import com.centsible.core.ledger.DedupKeys;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.money.Money;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * The common shape every import source produces (manual, chat, CSV, and later PDF, email, receipts).
 *
 * @param amount      positive; the sign is carried by {@code direction}
 * @param description untrusted text from the source; stored as data, never interpreted
 * @param accountId   the user's account the row belongs to
 * @param reference   the source's own reference (bank ref, UPI RRN, cheque number); optional
 */
public record NormalizedTransaction(LocalDate date, Money amount, TransactionDirection direction, String description,
                                    UUID accountId, TransactionSource source, String reference) {

    public NormalizedTransaction {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(source, "source");
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("amount must be positive");
        }
        reference = DedupKeys.normalizeReference(reference);
    }

    /** The cross-source dedup key, or null when there is no reference. */
    public String dedupHash() {
        return DedupKeys.hash(accountId, date, TransactionService.signed(direction.toKind(), amount), reference);
    }
}
