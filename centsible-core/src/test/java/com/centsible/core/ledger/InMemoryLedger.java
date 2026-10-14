package com.centsible.core.ledger;

import com.centsible.core.idempotency.IdempotencyRecord;
import com.centsible.core.idempotency.IdempotencyRecordRepository;
import com.centsible.core.idempotency.IdempotentExecutor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Real services over in-memory repositories, for unit tests without a database. The fake transaction
 * restores every table on exception, like a rollback. Each table mimics the unique constraints the
 * tests rely on: (user_id, idempotency_key) for idempotency records and one reversal per transaction.
 */
public final class InMemoryLedger {

    public static final Instant NOW = Instant.parse("2026-03-15T06:30:00Z");

    final Map<UUID, Account> accountRows = new LinkedHashMap<>();
    public final Map<UUID, LedgerTransaction> transactionRows = new LinkedHashMap<>();
    final Map<UUID, LedgerEntry> entryRows = new LinkedHashMap<>();
    final Map<UUID, IdempotencyRecord> idempotencyRows = new LinkedHashMap<>();
    public final Map<UUID, TransactionOrigin> originRows = new LinkedHashMap<>();

    final AccountRepository accounts = mock(AccountRepository.class);
    final LedgerTransactionRepository transactions = mock(LedgerTransactionRepository.class);
    final LedgerEntryRepository entries = mock(LedgerEntryRepository.class);
    final IdempotencyRecordRepository idempotencyRecords = mock(IdempotencyRecordRepository.class);
    final TransactionOriginRepository origins = mock(TransactionOriginRepository.class);

    public final Clock clock = Clock.fixed(NOW, java.time.ZoneOffset.UTC);
    final IdempotentExecutor executor;
    final LedgerWriter writer;
    public final AccountService accountService;
    public final TransactionService transactionService;

    /** Number of transactions run, including replays and rollbacks. */
    int transactionsRun;

    public InMemoryLedger() {
        stubAccounts();
        stubTransactions();
        stubEntries();
        stubIdempotencyRecords();
        stubOrigins();
        executor = new IdempotentExecutor(idempotencyRecords, new RollbackOnException(), clock);
        writer = new LedgerWriter(accounts, transactions, entries, clock);
        accountService = new AccountService(accounts, entries, writer, executor, clock);
        transactionService = new TransactionService(transactions, entries, writer, executor, origins);
    }

    /** Creates a user-facing account directly, bypassing the service. */
    public Account givenAccount(UUID userId, AccountType type) {
        Account account = new Account(UUID.randomUUID(), userId, type.name(), type, com.centsible.core.money.Money.INR, NOW);
        accountRows.put(account.getId(), account);
        return account;
    }

    List<LedgerEntry> entriesOf(UUID transactionId) {
        return entryRows.values().stream().filter(entry -> entry.getTransactionId().equals(transactionId)).toList();
    }

    private void stubAccounts() {
        when(accounts.save(any(Account.class))).thenAnswer(invocation -> {
            Account account = invocation.getArgument(0);
            accountRows.put(account.getId(), account);
            return account;
        });
        when(accounts.findByIdAndUserId(any(), any())).thenAnswer(invocation -> Optional
                .ofNullable(accountRows.get(invocation.<UUID>getArgument(0)))
                .filter(account -> account.getUserId().equals(invocation.getArgument(1))));
        when(accounts.findByUserIdAndTypeNotOrderByCreatedAtAscIdAsc(any(), any())).thenAnswer(invocation ->
                accountRows.values().stream()
                        .filter(account -> account.getUserId().equals(invocation.getArgument(0)))
                        .filter(account -> account.getType() != invocation.getArgument(1))
                        .toList());
        when(accounts.findByUserIdAndTypeAndCurrencyCode(any(), any(), anyString())).thenAnswer(invocation ->
                accountRows.values().stream()
                        .filter(account -> account.getUserId().equals(invocation.getArgument(0)))
                        .filter(account -> account.getType() == invocation.getArgument(1))
                        .filter(account -> account.getCurrency().getCurrencyCode().equals(invocation.getArgument(2)))
                        .findFirst());
        when(accounts.insertExternalAccountIfAbsent(any(), any(), anyString(), any())).thenAnswer(invocation -> {
            UUID userId = invocation.getArgument(1);
            String currency = invocation.getArgument(2);
            boolean exists = accountRows.values().stream().anyMatch(account -> account.getUserId().equals(userId)
                    && account.getType() == AccountType.EXTERNAL
                    && account.getCurrency().getCurrencyCode().equals(currency));
            if (exists) {
                return 0;
            }
            Account external = new Account(invocation.getArgument(0), userId, "External", AccountType.EXTERNAL,
                    Currency.getInstance(currency), invocation.getArgument(3));
            accountRows.put(external.getId(), external);
            return 1;
        });
    }

    private void stubTransactions() {
        when(transactions.save(any(LedgerTransaction.class))).thenAnswer(invocation -> {
            LedgerTransaction transaction = invocation.getArgument(0);
            UUID reverses = transaction.getReversesTransactionId();
            if (reverses != null && transactionRows.values().stream()
                    .anyMatch(other -> reverses.equals(other.getReversesTransactionId()))) {
                throw new DataIntegrityViolationException("ux_ledger_transaction_reverses");
            }
            transactionRows.put(transaction.getId(), transaction);
            return transaction;
        });
        when(transactions.saveAndFlush(any(LedgerTransaction.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(transactions.findByIdAndUserId(any(), any())).thenAnswer(invocation -> Optional
                .ofNullable(transactionRows.get(invocation.<UUID>getArgument(0)))
                .filter(transaction -> transaction.getUserId().equals(invocation.getArgument(1))));
        when(transactions.findByUserIdAndReversesTransactionId(any(), any())).thenAnswer(invocation ->
                transactionRows.values().stream()
                        .filter(transaction -> transaction.getUserId().equals(invocation.getArgument(0)))
                        .filter(transaction -> invocation.getArgument(1).equals(transaction.getReversesTransactionId()))
                        .findFirst());
        when(transactions.findReversalsOf(any(), anyCollection())).thenAnswer(invocation -> {
            UUID userId = invocation.getArgument(0);
            Collection<UUID> ids = invocation.getArgument(1);
            List<Object[]> rows = new ArrayList<>();
            for (LedgerTransaction transaction : transactionRows.values()) {
                if (transaction.getUserId().equals(userId) && ids.contains(transaction.getReversesTransactionId())) {
                    rows.add(new Object[] {transaction.getReversesTransactionId(), transaction.getId()});
                }
            }
            return rows;
        });
    }

    private void stubEntries() {
        when(entries.saveAll(anyList())).thenAnswer(invocation -> {
            List<LedgerEntry> saved = invocation.getArgument(0);
            saved.forEach(entry -> entryRows.put(entry.getId(), entry));
            return saved;
        });
        when(entries.findByUserIdAndTransactionIdOrderByAmountAsc(any(), any())).thenAnswer(invocation ->
                entryRows.values().stream()
                        .filter(entry -> entry.getUserId().equals(invocation.getArgument(0)))
                        .filter(entry -> entry.getTransactionId().equals(invocation.getArgument(1)))
                        .sorted(Comparator.comparing(LedgerEntry::getAmount))
                        .toList());
        when(entries.sumForAccount(any(), any())).thenAnswer(invocation -> sum(entryRows.values().stream()
                .filter(entry -> entry.getUserId().equals(invocation.getArgument(0)))
                .filter(entry -> entry.getAccountId().equals(invocation.getArgument(1)))
                .toList()));
        when(entries.sumForAccountAsOf(any(), any(), any())).thenAnswer(invocation -> sum(entryRows.values().stream()
                .filter(entry -> entry.getUserId().equals(invocation.getArgument(0)))
                .filter(entry -> entry.getAccountId().equals(invocation.getArgument(1)))
                .filter(entry -> !entry.getEntryDate().isAfter(invocation.getArgument(2)))
                .toList()));
        when(entries.sumsByAccount(any())).thenAnswer(invocation -> {
            Map<UUID, List<LedgerEntry>> byAccount = new LinkedHashMap<>();
            entryRows.values().stream()
                    .filter(entry -> entry.getUserId().equals(invocation.getArgument(0)))
                    .forEach(entry -> byAccount.computeIfAbsent(entry.getAccountId(), id -> new ArrayList<>()).add(entry));
            List<Object[]> rows = new ArrayList<>();
            byAccount.forEach((accountId, list) -> rows.add(new Object[] {accountId, sum(list)}));
            return rows;
        });
    }

    private void stubIdempotencyRecords() {
        when(idempotencyRecords.saveAndFlush(any(IdempotencyRecord.class))).thenAnswer(invocation -> {
            IdempotencyRecord record = invocation.getArgument(0);
            boolean duplicate = idempotencyRows.values().stream().anyMatch(existing ->
                    existing.getUserId().equals(record.getUserId())
                            && existing.getIdempotencyKey().equals(record.getIdempotencyKey()));
            if (duplicate) {
                throw new DataIntegrityViolationException("ux_idempotency_record_user_key");
            }
            idempotencyRows.put(record.getId(), record);
            return record;
        });
        when(idempotencyRecords.findByUserIdAndIdempotencyKey(any(), anyString())).thenAnswer(invocation ->
                idempotencyRows.values().stream()
                        .filter(record -> record.getUserId().equals(invocation.getArgument(0)))
                        .filter(record -> record.getIdempotencyKey().equals(invocation.getArgument(1)))
                        .findFirst());
    }

    /** Mimics ux_transaction_origin_dedup: one dedup hash per user. */
    private void stubOrigins() {
        when(origins.saveAndFlush(any(TransactionOrigin.class))).thenAnswer(invocation -> {
            TransactionOrigin origin = invocation.getArgument(0);
            if (origin.getDedupHash() != null && originRows.values().stream().anyMatch(existing ->
                    existing.getUserId().equals(origin.getUserId())
                            && origin.getDedupHash().equals(existing.getDedupHash()))) {
                throw new DataIntegrityViolationException("ux_transaction_origin_dedup");
            }
            originRows.put(origin.getTransactionId(), origin);
            return origin;
        });
        when(origins.findExistingHashes(any(), anyCollection())).thenAnswer(invocation -> {
            UUID userId = invocation.getArgument(0);
            Collection<String> hashes = invocation.getArgument(1);
            return originRows.values().stream()
                    .filter(origin -> origin.getUserId().equals(userId))
                    .map(TransactionOrigin::getDedupHash)
                    .filter(hash -> hash != null && hashes.contains(hash))
                    .toList();
        });
        when(origins.findSources(any(), anyCollection())).thenAnswer(invocation -> {
            UUID userId = invocation.getArgument(0);
            Collection<UUID> ids = invocation.getArgument(1);
            return originRows.values().stream()
                    .filter(origin -> origin.getUserId().equals(userId))
                    .filter(origin -> ids.contains(origin.getTransactionId()))
                    .map(origin -> new Object[] {origin.getTransactionId(), origin.getSource()})
                    .toList();
        });
        when(origins.findByTransactionIdAndUserId(any(), any())).thenAnswer(invocation -> Optional
                .ofNullable(originRows.get(invocation.<UUID>getArgument(0)))
                .filter(origin -> origin.getUserId().equals(invocation.getArgument(1))));
        when(transactions.findLiveAmounts(any(), any(), any(), any())).thenAnswer(invocation ->
                transactionRows.values().stream()
                        .filter(t -> t.getUserId().equals(invocation.getArgument(0)))
                        .filter(t -> t.getAccountId().equals(invocation.getArgument(1)))
                        .filter(t -> !t.getTransactionDate().isBefore(invocation.getArgument(2))
                                && !t.getTransactionDate().isAfter(invocation.getArgument(3)))
                        .filter(t -> !t.isReversal())
                        .filter(t -> transactionRows.values().stream()
                                .noneMatch(r -> t.getId().equals(r.getReversesTransactionId())))
                        .map(t -> new Object[] {t.getTransactionDate(), t.getKind(), t.getAmount().toBigDecimal()})
                        .toList());
    }

    /** SUM() semantics: null when there are no rows. */
    private static BigDecimal sum(List<LedgerEntry> list) {
        if (list.isEmpty()) {
            return null;
        }
        return list.stream()
                .map(entry -> entry.getAmount().toBigDecimal())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Runs the callback; on exception restores every table as it was, like a database rollback. */
    private final class RollbackOnException implements TransactionOperations {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            transactionsRun++;
            Map<UUID, Account> accountsBefore = new LinkedHashMap<>(accountRows);
            Map<UUID, LedgerTransaction> transactionsBefore = new LinkedHashMap<>(transactionRows);
            Map<UUID, LedgerEntry> entriesBefore = new LinkedHashMap<>(entryRows);
            Map<UUID, IdempotencyRecord> recordsBefore = new LinkedHashMap<>(idempotencyRows);
            Map<UUID, TransactionOrigin> originsBefore = new LinkedHashMap<>(originRows);
            try {
                return action.doInTransaction(null);
            } catch (RuntimeException e) {
                restore(accountRows, accountsBefore);
                restore(transactionRows, transactionsBefore);
                restore(entryRows, entriesBefore);
                restore(idempotencyRows, recordsBefore);
                restore(originRows, originsBefore);
                throw e;
            }
        }

        private <K, V> void restore(Map<K, V> table, Map<K, V> snapshot) {
            table.clear();
            table.putAll(Objects.requireNonNull(snapshot));
        }
    }
}
