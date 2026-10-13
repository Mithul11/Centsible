package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** {@link LedgerReader} over the ledger tables. Balances are always derived from entries. */
@Service
public class LedgerHistoryService implements LedgerReader {

    private final LedgerEntryRepository entries;
    private final LedgerTransactionRepository transactions;
    private final AccountRepository accounts;
    private final LedgerWriter ledger;

    LedgerHistoryService(LedgerEntryRepository entries, LedgerTransactionRepository transactions,
                         AccountRepository accounts, LedgerWriter ledger) {
        this.entries = entries;
        this.transactions = transactions;
        this.accounts = accounts;
        this.ledger = ledger;
    }

    @Override
    @Transactional(readOnly = true)
    public AccountActivity accountActivity(UUID userId, UUID accountId, LocalDate from, LocalDate to) {
        requireRange(from, to);
        Account account = ledger.requireUserAccount(userId, accountId);
        BigDecimal opening = entries.sumForAccountAsOf(userId, accountId, from.minusDays(1));
        Map<LocalDate, Money> changes = new LinkedHashMap<>();
        for (Object[] row : entries.dailyNetChanges(userId, accountId, from, to)) {
            changes.put((LocalDate) row[0], Money.of((BigDecimal) row[1], account.getCurrency()));
        }
        return new AccountActivity(accountId, account.getCurrency(),
                opening == null ? Money.zero(account.getCurrency()) : Money.of(opening, account.getCurrency()),
                Map.copyOf(changes));
    }

    @Override
    @Transactional(readOnly = true)
    public List<TransactionView> liveExpenses(UUID userId, LocalDate from, LocalDate to) {
        Objects.requireNonNull(userId, "userId");
        requireRange(from, to);
        return transactions.findLive(userId, TransactionKind.EXPENSE, from, to).stream()
                .map(transaction -> TransactionView.of(transaction, null))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<AccountView> accountsAsOf(UUID userId, LocalDate asOf) {
        Objects.requireNonNull(asOf, "asOf");
        return accounts.findByUserIdAndTypeNotOrderByCreatedAtAscIdAsc(userId, AccountType.EXTERNAL).stream()
                .map(account -> {
                    BigDecimal sum = entries.sumForAccountAsOf(userId, account.getId(), asOf);
                    Money balance = sum == null ? Money.zero(account.getCurrency())
                            : Money.fits(sum) ? Money.of(sum, account.getCurrency()) : null;
                    return AccountView.of(account, balance);
                })
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public AccountView requireAccount(UUID userId, UUID accountId) {
        Account account = ledger.requireUserAccount(userId, accountId);
        BigDecimal sum = entries.sumForAccount(userId, accountId);
        Money balance = sum == null ? Money.zero(account.getCurrency())
                : Money.fits(sum) ? Money.of(sum, account.getCurrency()) : null;
        return AccountView.of(account, balance);
    }

    private static void requireRange(LocalDate from, LocalDate to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (from.isAfter(to)) {
            throw new DomainValidationException("from must not be after to.");
        }
    }
}
