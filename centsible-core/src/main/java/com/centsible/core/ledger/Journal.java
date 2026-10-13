package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;

import java.util.Collection;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure double-entry rules: which postings a transaction makes, how a reversal negates them, and how a
 * balance is derived. No persistence here, so every rule is unit-testable with exact values.
 */
public final class Journal {

    private Journal() {
    }

    /**
     * The postings for a new transaction. See {@link TransactionKind} for the sign of each leg.
     *
     * @param amount positive for every kind except {@link TransactionKind#OPENING_BALANCE}, which may be
     *               negative but not zero
     */
    public static List<Posting> postingsFor(TransactionKind kind, UUID accountId, UUID counterAccountId, Money amount) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(counterAccountId, "counterAccountId");
        Objects.requireNonNull(amount, "amount");
        if (accountId.equals(counterAccountId)) {
            throw new DomainValidationException("A transaction needs two different accounts.");
        }
        if (amount.isZero()) {
            throw new DomainValidationException("Amount must not be zero.");
        }
        if (kind != TransactionKind.OPENING_BALANCE && amount.isNegative()) {
            throw new DomainValidationException("Amount must be positive.");
        }
        List<Posting> postings = switch (kind) {
            case EXPENSE, TRANSFER -> List.of(
                    new Posting(accountId, amount.negate()),
                    new Posting(counterAccountId, amount));
            case INCOME, OPENING_BALANCE -> List.of(
                    new Posting(accountId, amount),
                    new Posting(counterAccountId, amount.negate()));
        };
        requireBalanced(postings);
        return postings;
    }

    /** The reversing postings: every original leg negated, so original + reversal nets to zero per account. */
    public static List<Posting> reversalOf(List<Posting> original) {
        requireBalanced(original);
        List<Posting> reversed = original.stream().map(Posting::reversed).toList();
        requireBalanced(reversed);
        return reversed;
    }

    /** At least two legs, one currency, summing to exactly zero. */
    public static void requireBalanced(List<Posting> postings) {
        Objects.requireNonNull(postings, "postings");
        if (postings.size() < 2) {
            throw new IllegalStateException("A transaction needs at least two postings.");
        }
        Currency currency = postings.getFirst().amount().currency();
        Money total = Money.sum(postings.stream().map(Posting::amount).toList(), currency);
        if (!total.isZero()) {
            throw new IllegalStateException("Postings must sum to zero but sum to " + total + ".");
        }
    }

    /** An account's balance is the sum of its postings; there is no stored balance to drift. */
    public static Money balanceOf(UUID accountId, Collection<Posting> postings, Currency currency) {
        Objects.requireNonNull(accountId, "accountId");
        return Money.sum(postings.stream()
                .filter(posting -> posting.accountId().equals(accountId))
                .map(Posting::amount)
                .toList(), currency);
    }
}
