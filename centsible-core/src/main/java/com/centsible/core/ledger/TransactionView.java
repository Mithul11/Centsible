package com.centsible.core.ledger;

import com.centsible.core.money.Money;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A transaction as shown to its owner.
 *
 * @param toAccountId           the destination of a transfer; null for other kinds
 * @param reversesTransactionId set when this transaction is a reversal of another
 * @param reversedByTransactionId set when this transaction has been reversed
 */
public record TransactionView(UUID id, TransactionKind kind, UUID accountId, UUID toAccountId, Money amount,
                              LocalDate date, String description, String category, List<String> tags,
                              List<SplitLine> splits, UUID reversesTransactionId, UUID reversedByTransactionId,
                              Instant createdAt, Instant updatedAt, long version) {

    static TransactionView of(LedgerTransaction transaction, UUID reversedBy) {
        UUID toAccount = transaction.getKind() == TransactionKind.TRANSFER ? transaction.getCounterAccountId() : null;
        return new TransactionView(transaction.getId(), transaction.getKind(), transaction.getAccountId(), toAccount,
                transaction.getAmount(), transaction.getTransactionDate(), transaction.getDescription(),
                transaction.getCategory(), transaction.getTags(), transaction.getSplits(),
                transaction.getReversesTransactionId(), reversedBy, transaction.getCreatedAt(),
                transaction.getUpdatedAt(), transaction.getVersion());
    }
}
