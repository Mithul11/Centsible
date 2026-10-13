package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.money.Money;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The only place that writes ledger rows. Callers must already be inside a transaction (the
 * {@code IdempotentExecutor}'s), so the header and its entries commit or roll back together.
 */
@Component
class LedgerWriter {

    private final AccountRepository accounts;
    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entries;
    private final Clock clock;

    LedgerWriter(AccountRepository accounts, LedgerTransactionRepository transactions, LedgerEntryRepository entries,
                 Clock clock) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.entries = entries;
        this.clock = clock;
    }

    /** Truncated to microseconds, the precision Postgres stores, so a replayed response matches the original. */
    Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** The user's own, user-facing account; another user's account, or a system account, is "not found". */
    Account requireUserAccount(UUID userId, UUID accountId) {
        return accounts.findByIdAndUserId(accountId, userId)
                .filter(account -> account.getType().isUserFacing())
                .orElseThrow(() -> new NotFoundException("Account"));
    }

    /** The user's EXTERNAL counterpart account for a currency, created on first use. */
    Account externalAccount(UUID userId, Currency currency) {
        String code = currency.getCurrencyCode();
        return accounts.findByUserIdAndTypeAndCurrencyCode(userId, AccountType.EXTERNAL, code).orElseGet(() -> {
            accounts.insertExternalAccountIfAbsent(UUID.randomUUID(), userId, code, now());
            return accounts.findByUserIdAndTypeAndCurrencyCode(userId, AccountType.EXTERNAL, code)
                    .orElseThrow(() -> new IllegalStateException("External account was not created."));
        });
    }

    /**
     * Persists the header, then one entry per posting. The postings must balance to zero, and no affected
     * account's balance may leave the NUMERIC(19,4) range. Flushes so that constraint violations surface inside
     * the idempotent write; the deferred zero-sum check still runs at commit.
     */
    void post(LedgerTransaction header, List<Posting> postings) {
        Journal.requireBalanced(postings);
        for (Posting posting : postings) {
            if (!posting.amount().currency().equals(header.getCurrency())) {
                throw new IllegalStateException("Posting currency differs from the transaction currency.");
            }
        }
        requireRepresentableBalances(header.getUserId(), postings);
        transactions.save(header);
        entries.saveAll(postings.stream()
                .map(posting -> new LedgerEntry(UUID.randomUUID(), header.getUserId(), header.getId(), posting,
                        header.getTransactionDate(), header.getCreatedAt()))
                .toList());
        transactions.flush();
    }

    /**
     * Rejects the write if any affected account's balance after it (current sum of entries plus this write's
     * postings, computed on raw {@code BigDecimal} so it cannot overflow) would be outside what {@code Money}
     * and NUMERIC(19,4) can hold. Entries are immutable, so letting such a write through would break balance
     * reads until it was reversed. Covers the EXTERNAL counterpart too.
     */
    private void requireRepresentableBalances(UUID userId, List<Posting> postings) {
        Map<UUID, BigDecimal> deltas = new LinkedHashMap<>();
        for (Posting posting : postings) {
            deltas.merge(posting.accountId(), posting.amount().toBigDecimal(), BigDecimal::add);
        }
        deltas.forEach((accountId, delta) -> {
            BigDecimal current = entries.sumForAccount(userId, accountId);
            BigDecimal projected = current == null ? delta : current.add(delta);
            if (!Money.fits(projected)) {
                throw new DomainValidationException(
                        "This transaction would take an account balance beyond the supported range.");
            }
        });
    }
}
