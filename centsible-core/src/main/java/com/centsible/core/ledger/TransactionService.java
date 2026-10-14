package com.centsible.core.ledger;

import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentExecutor;
import com.centsible.core.idempotency.IdempotentOperation;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.idempotency.RequestFingerprint;
import com.centsible.core.ledger.LedgerCommands.Origin;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.ledger.LedgerCommands.Reverse;
import com.centsible.core.ledger.LedgerCommands.TransactionFilter;
import com.centsible.core.ledger.LedgerCommands.UpdateDetails;
import com.centsible.core.money.Money;
import com.centsible.core.safety.InjectionDetector;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Records, edits, reverses and searches transactions. Every method takes the requesting user's ID; a
 * transaction or account belonging to someone else is reported as not found.
 */
@Service
public class TransactionService {

    public static final int MAX_PAGE_SIZE = 100;
    /** Longest accepted description search text, after trimming. */
    public static final int MAX_TEXT_QUERY_LENGTH = 100;

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("transactionDate"),
            Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entries;
    private final LedgerWriter ledger;
    private final IdempotentExecutor idempotent;
    private final TransactionOriginRepository origins;

    TransactionService(LedgerTransactionRepository transactions, LedgerEntryRepository entries, LedgerWriter ledger,
                       IdempotentExecutor idempotent, TransactionOriginRepository origins) {
        this.transactions = transactions;
        this.entries = entries;
        this.ledger = ledger;
        this.idempotent = idempotent;
        this.origins = origins;
    }

    /** Records a manually entered transaction (source {@link TransactionSource#MANUAL}, no reference). */
    public IdempotentResult<TransactionView> record(UUID userId, IdempotencyKey key, RecordTransaction command) {
        return record(userId, key, command, Origin.manual());
    }

    /**
     * Records an expense, income or transfer between the user's own accounts as balanced ledger entries.
     * Retrying with the same key and request returns the original transaction and posts nothing.
     *
     * <p>The origin (source, reference, dedup key and any prompt-injection flags found in the description) is
     * stored in the same database transaction. If the dedup key already exists for this user, the unique index
     * rejects the write and nothing is posted ({@code DataIntegrityViolationException}).
     */
    public IdempotentResult<TransactionView> record(UUID userId, IdempotencyKey key, RecordTransaction command,
                                                    Origin origin) {
        return record(userId, key, command, origin, null);
    }

    /**
     * As {@link #record(UUID, IdempotencyKey, RecordTransaction, Origin)}, but when the command has no category the
     * transaction is stored with {@code defaultCategory} (for example one derived from the user's rules at write
     * time). The default is deliberately <em>not</em> part of the request fingerprint: only what the client sent is,
     * so an identical retry still replays after the server-side default has changed.
     */
    public IdempotentResult<TransactionView> record(UUID userId, IdempotencyKey key, RecordTransaction command,
                                                    Origin origin, String defaultCategory) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(key, "key");
        if (origin == null || origin.source() == null) {
            throw new DomainValidationException("source is required.");
        }
        String reference = DedupKeys.normalizeReference(origin.reference());
        TransactionKind kind = command.kind();
        if (kind == null || !kind.isUserRecordable()) {
            throw new DomainValidationException("Kind must be one of EXPENSE, INCOME, TRANSFER.");
        }
        if (command.accountId() == null) {
            throw new DomainValidationException("accountId is required.");
        }
        if (kind == TransactionKind.TRANSFER) {
            if (command.toAccountId() == null) {
                throw new DomainValidationException("toAccountId is required for a transfer.");
            }
            if (command.toAccountId().equals(command.accountId())) {
                throw new DomainValidationException("A transfer needs two different accounts.");
            }
        } else if (command.toAccountId() != null) {
            throw new DomainValidationException("toAccountId is only allowed for a transfer.");
        }
        Money amount = command.amount();
        if (amount == null || !amount.isPositive()) {
            throw new DomainValidationException("Amount must be positive.");
        }
        if (command.date() == null) {
            throw new DomainValidationException("date is required.");
        }
        String description = TransactionLabels.description(command.description());
        String requestedCategory = TransactionLabels.category(command.category());
        String category = requestedCategory != null ? requestedCategory : TransactionLabels.category(defaultCategory);
        List<String> tags = TransactionLabels.tags(command.tags());
        List<SplitLine> splits = TransactionLabels.splits(kind, amount, command.splits());

        String fingerprint = RequestFingerprint.of(kind, command.accountId(), command.toAccountId(),
                amount.toPlainString(), amount.currency().getCurrencyCode(), command.date(), description,
                requestedCategory, tags, splits.stream().map(TransactionService::splitFingerprint).toList(),
                origin.source(), reference);
        String injectionFlags = InjectionDetector.toStorage(InjectionDetector.scan(description));

        return idempotent.execute(userId, key, IdempotentOperation.RECORD_TRANSACTION, fingerprint, transactionId -> {
            Account account = ledger.requireUserAccount(userId, command.accountId());
            requireCurrency(account, amount);
            Account counter;
            if (kind == TransactionKind.TRANSFER) {
                counter = ledger.requireUserAccount(userId, command.toAccountId());
                requireCurrency(counter, amount);
            } else {
                counter = ledger.externalAccount(userId, amount.currency());
            }
            Instant now = ledger.now();
            LedgerTransaction header = new LedgerTransaction(transactionId, userId, kind, account.getId(),
                    counter.getId(), amount, command.date(), null, key.value(), now);
            header.replaceDetails(description, category, tags, splits, now);
            ledger.post(header, Journal.postingsFor(kind, account.getId(), counter.getId(), amount));
            String dedupHash = DedupKeys.hash(account.getId(), command.date(), signed(kind, amount), reference);
            origins.saveAndFlush(new TransactionOrigin(transactionId, userId, origin.source(), reference, dedupHash,
                    injectionFlags, now));
        }, this::loadTransaction);
    }

    /**
     * Claims {@code key} for a whole multi-transaction request (an import confirm) described by
     * {@code requestFingerprint}, before any of its transactions are recorded. The first call stores the claim; a
     * retry with the same fingerprint returns {@code replayed = true}; the same key with a different fingerprint
     * (more rows, fewer rows, changed rows, another operation) throws
     * {@link com.centsible.core.idempotency.IdempotencyKeyReusedException} and nothing is recorded.
     *
     * @return the batch ID, stable across retries
     */
    public IdempotentResult<UUID> claimBatch(UUID userId, IdempotencyKey key, String requestFingerprint) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(requestFingerprint, "requestFingerprint");
        return idempotent.execute(userId, key, IdempotentOperation.CONFIRM_IMPORT, requestFingerprint,
                batchId -> { }, (owner, batchId) -> batchId);
    }

    /** The amount as seen from the primary account: negative for expenses and outgoing transfers. */
    public static Money signed(TransactionKind kind, Money amount) {
        return kind == TransactionKind.INCOME ? amount : amount.negate();
    }

    /** Which of {@code dedupHashes} the user has already recorded. */
    @Transactional(readOnly = true)
    public Set<String> existingDedupHashes(UUID userId, Collection<String> dedupHashes) {
        Objects.requireNonNull(userId, "userId");
        List<String> wanted = dedupHashes.stream().filter(Objects::nonNull).distinct().toList();
        if (wanted.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(origins.findExistingHashes(userId, wanted));
    }

    /**
     * Keys ({@link #similarityKey}) of the user's live transactions on an account between two dates, inclusive.
     * A row with no reference whose key is in this set is a likely duplicate of something already recorded.
     */
    @Transactional(readOnly = true)
    public Set<String> similarityKeys(UUID userId, UUID accountId, LocalDate from, LocalDate to) {
        Set<String> keys = new HashSet<>();
        for (Object[] row : transactions.findLiveAmounts(userId, accountId, from, to)) {
            keys.add(similarityKey((LocalDate) row[0], (TransactionKind) row[1], (java.math.BigDecimal) row[2]));
        }
        return keys;
    }

    /** Same account is implied; scale-independent in the amount. */
    public static String similarityKey(LocalDate date, TransactionKind kind, java.math.BigDecimal amount) {
        return date + "|" + kind + "|" + amount.stripTrailingZeros().toPlainString();
    }

    /** The source and reference a transaction was recorded with; empty for opening balances and reversals. */
    @Transactional(readOnly = true)
    public java.util.Optional<Origin> originOf(UUID userId, UUID transactionId) {
        return origins.findByTransactionIdAndUserId(transactionId, userId)
                .map(origin -> new Origin(origin.getSource(), origin.getReference()));
    }

    /**
     * Corrects a transaction by posting its negated entries as a new transaction. The original is kept
     * unchanged. A transaction can be reversed once, and a reversal cannot itself be reversed.
     */
    public IdempotentResult<TransactionView> reverse(UUID userId, UUID transactionId, IdempotencyKey key,
                                                     Reverse command) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(transactionId, "transactionId");
        Objects.requireNonNull(key, "key");
        String reason = TransactionLabels.description(command.reason());
        String fingerprint = RequestFingerprint.of(transactionId, command.date(), reason);

        return idempotent.execute(userId, key, IdempotentOperation.REVERSE_TRANSACTION, fingerprint, reversalId -> {
            LedgerTransaction original = requireTransaction(userId, transactionId);
            if (original.isReversal()) {
                throw new ConflictException("A reversal cannot be reversed; record a new transaction instead.");
            }
            if (transactions.findByUserIdAndReversesTransactionId(userId, transactionId).isPresent()) {
                throw new ConflictException("This transaction has already been reversed.");
            }
            List<Posting> originalPostings = entries.findByUserIdAndTransactionIdOrderByAmountAsc(userId, transactionId)
                    .stream().map(LedgerEntry::toPosting).toList();
            Instant now = ledger.now();
            LedgerTransaction reversal = new LedgerTransaction(reversalId, userId, original.getKind(),
                    original.getAccountId(), original.getCounterAccountId(), original.getAmount(),
                    command.date() == null ? original.getTransactionDate() : command.date(), transactionId,
                    key.value(), now);
            // Same category, tags and splits as the original, so category totals net out too.
            reversal.replaceDetails(reason == null ? "Reversal" : reason, original.getCategory(), original.getTags(),
                    original.getSplits(), now);
            ledger.post(reversal, Journal.reversalOf(originalPostings));
        }, this::loadTransaction);
    }

    /**
     * Replaces description, category, tags and splits. Amounts, accounts and dates cannot be edited; reverse
     * and re-record instead. Not money-moving, so no idempotency key: the version check prevents lost updates.
     */
    @Transactional
    public TransactionView updateDetails(UUID userId, UUID transactionId, UpdateDetails command) {
        LedgerTransaction transaction = requireTransaction(userId, transactionId);
        if (transaction.getVersion() != command.expectedVersion()) {
            throw new ConflictException("The transaction was changed by another request; reload and try again.");
        }
        String description = TransactionLabels.description(command.description());
        String category = TransactionLabels.category(command.category());
        List<String> tags = TransactionLabels.tags(command.tags());
        List<SplitLine> splits = TransactionLabels.splits(transaction.getKind(), transaction.getAmount(),
                command.splits());
        transaction.replaceDetails(description, category, tags, splits, ledger.now());
        transactions.saveAndFlush(transaction);
        return TransactionView.of(transaction, reversedBy(userId, transactionId), sourceOf(userId, transactionId));
    }

    @Transactional(readOnly = true)
    public TransactionView get(UUID userId, UUID transactionId) {
        return loadTransaction(userId, transactionId);
    }

    /** Newest first. Filters are optional; the owner scope is not. */
    @Transactional(readOnly = true)
    public Page<TransactionView> search(UUID userId, TransactionFilter filter, int page, int size) {
        Objects.requireNonNull(userId, "userId");
        TransactionFilter criteria = filter == null ? TransactionFilter.none() : filter;
        if (page < 0) {
            throw new DomainValidationException("page must not be negative.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new DomainValidationException("size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        if (criteria.from() != null && criteria.to() != null && criteria.from().isAfter(criteria.to())) {
            throw new DomainValidationException("from must not be after to.");
        }
        if (criteria.minAmount() != null && criteria.maxAmount() != null
                && criteria.minAmount().isGreaterThan(criteria.maxAmount())) {
            throw new DomainValidationException("minAmount must not be greater than maxAmount.");
        }
        String category = TransactionLabels.category(criteria.category());
        if (criteria.uncategorized() && category != null) {
            throw new DomainValidationException("category and uncategorized cannot be combined.");
        }
        TransactionFilter normalized = new TransactionFilter(criteria.from(), criteria.to(), category,
                criteria.accountId(), criteria.minAmount(), criteria.maxAmount(), criteria.uncategorized(),
                textQuery(criteria.text()));

        Page<LedgerTransaction> found = transactions.findAll(TransactionSpecifications.ownedBy(userId, normalized),
                PageRequest.of(page, size, NEWEST_FIRST));
        List<UUID> ids = found.getContent().stream().map(LedgerTransaction::getId).toList();
        Map<UUID, UUID> reversals = reversalsOf(userId, ids);
        Map<UUID, TransactionSource> sources = sourcesOf(userId, ids);
        return found.map(transaction -> TransactionView.of(transaction, reversals.get(transaction.getId()),
                sources.get(transaction.getId())));
    }

    /** Trimmed; null when blank. Longer than {@link #MAX_TEXT_QUERY_LENGTH} is rejected, not truncated. */
    static String textQuery(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.length() > MAX_TEXT_QUERY_LENGTH) {
            throw new DomainValidationException("q must be at most " + MAX_TEXT_QUERY_LENGTH + " characters.");
        }
        return trimmed;
    }

    private TransactionView loadTransaction(UUID userId, UUID transactionId) {
        return TransactionView.of(requireTransaction(userId, transactionId), reversedBy(userId, transactionId),
                sourceOf(userId, transactionId));
    }

    private TransactionSource sourceOf(UUID userId, UUID transactionId) {
        return origins.findByTransactionIdAndUserId(transactionId, userId)
                .map(TransactionOrigin::getSource)
                .orElse(null);
    }

    /** One query for the whole page, never one per transaction. */
    private Map<UUID, TransactionSource> sourcesOf(UUID userId, List<UUID> ids) {
        Map<UUID, TransactionSource> sources = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Object[] row : origins.findSources(userId, ids)) {
                sources.put((UUID) row[0], (TransactionSource) row[1]);
            }
        }
        return sources;
    }

    private LedgerTransaction requireTransaction(UUID userId, UUID transactionId) {
        return transactions.findByIdAndUserId(transactionId, userId)
                .orElseThrow(() -> new NotFoundException("Transaction"));
    }

    private UUID reversedBy(UUID userId, UUID transactionId) {
        return transactions.findByUserIdAndReversesTransactionId(userId, transactionId)
                .map(LedgerTransaction::getId)
                .orElse(null);
    }

    private Map<UUID, UUID> reversalsOf(UUID userId, List<UUID> ids) {
        Map<UUID, UUID> reversals = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Object[] row : transactions.findReversalsOf(userId, ids)) {
                reversals.put((UUID) row[0], (UUID) row[1]);
            }
        }
        return reversals;
    }

    private static void requireCurrency(Account account, Money amount) {
        if (!account.getCurrency().equals(amount.currency())) {
            throw new DomainValidationException("Amount must be in the account's currency ("
                    + account.getCurrency().getCurrencyCode() + ").");
        }
    }

    private static String splitFingerprint(SplitLine split) {
        return RequestFingerprint.of(split.amount().toPlainString(), split.category(), split.note());
    }
}
