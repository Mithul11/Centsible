package com.centsible.core.importing;

import com.centsible.core.categorization.CategorizationInput;
import com.centsible.core.categorization.CategorizationService;
import com.centsible.core.categorization.CategorySuggestion;
import com.centsible.core.categorization.CategoryRuleService;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.TimeZones;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.idempotency.RequestFingerprint;
import com.centsible.core.importing.ChatEntryParser.ChatEntry;
import com.centsible.core.importing.ParseResult.ParsedRow;
import com.centsible.core.importing.ParseResult.RowError;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerCommands.Origin;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.ledger.TransactionLabels;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import com.centsible.core.safety.InjectionDetector;
import com.centsible.core.safety.InjectionFlag;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Preview-then-confirm import for every source.
 *
 * <p><b>Preview</b> parses the input and reports, per row, the normalised transaction, its duplicate status, a
 * suggested category and any prompt-injection flags. It only reads: nothing is persisted.
 *
 * <p><b>Confirm</b> records the rows the user kept, one ledger transaction per row through
 * {@link TransactionService#record}, each with its own idempotency key derived from the request's key and the
 * row's position. The client's key is first claimed for the whole request ({@link TransactionService#claimBatch}),
 * so reusing it with a different body is refused before anything is posted. Retrying the identical confirm
 * replays rows already recorded and records the rest; a row whose dedup key
 * is already recorded (from any source) is skipped by the database's unique index, never posted twice.
 */
@Service
public class ImportService {

    private static final Set<TransactionSource> ENTRY_SOURCES = Set.of(TransactionSource.MANUAL, TransactionSource.CHAT);
    private static final Set<TransactionSource> STATEMENT_SOURCES = Set.of(TransactionSource.CSV,
            TransactionSource.PDF, TransactionSource.EMAIL);

    private final StatementParsers parsers;
    private final AccountService accounts;
    private final TransactionService transactions;
    private final CategorizationService categorization;
    private final CategoryRuleService rules;
    private final Clock clock;

    public ImportService(StatementParsers parsers, AccountService accounts, TransactionService transactions,
                         CategorizationService categorization, CategoryRuleService rules, Clock clock) {
        this.parsers = parsers;
        this.accounts = accounts;
        this.transactions = transactions;
        this.categorization = categorization;
        this.rules = rules;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ model

    public enum DuplicateStatus {
        /** Nothing similar is recorded. */
        NONE,
        /** The same (account, date, amount, reference) is already recorded; confirm will skip it. */
        DUPLICATE,
        /** An earlier row in this input has the same dedup key; confirm will skip it. */
        DUPLICATE_IN_BATCH,
        /** No reference to match on, but a transaction with the same account, date and amount exists. */
        POSSIBLE_DUPLICATE
    }

    public record PreviewRow(int lineNumber, NormalizedTransaction transaction, DuplicateStatus duplicate,
                             CategorySuggestion suggestedCategory, Set<InjectionFlag> flags) {
    }

    public record Preview(String formatId, UUID accountId, TransactionSource source, List<PreviewRow> rows,
                          List<RowError> errors) {
    }

    /** One manually entered row to preview. */
    public record ManualRow(LocalDate date, Money amount, TransactionDirection direction, String description,
                            String reference) {
    }

    /** A row the user confirmed, as returned by the preview (possibly with a changed category). */
    public record ConfirmRow(LocalDate date, Money amount, TransactionDirection direction, String description,
                             String reference, String category) {
    }

    public record ConfirmCommand(UUID accountId, TransactionSource source, List<ConfirmRow> rows) {
    }

    public enum ConfirmStatus {
        /** Recorded by this request. */
        CREATED,
        /** Recorded by an earlier attempt with the same Idempotency-Key; returned unchanged. */
        ALREADY_CONFIRMED,
        /** Not recorded: the same (account, date, amount, reference) already exists. */
        SKIPPED_DUPLICATE
    }

    /** @param transactionId null when skipped */
    public record ConfirmedRow(int index, ConfirmStatus status, UUID transactionId) {
    }

    public record ConfirmResult(UUID accountId, TransactionSource source, List<ConfirmedRow> rows) {
        public long count(ConfirmStatus status) {
            return rows.stream().filter(row -> row.status() == status).count();
        }
    }

    // ------------------------------------------------------------------ preview

    public Preview previewStatement(UUID userId, UUID accountId, StatementFile file, String formatId) {
        requireInrAccount(userId, accountId);
        StatementParser parser = parsers.select(file, formatId);
        ParseResult result = parser.parse(file, accountId);
        TransactionSource source = file.kind() == StatementFile.Kind.PDF ? TransactionSource.PDF : TransactionSource.CSV;
        return preview(userId, accountId, source, parser.formatId(), result.rows(), result.errors());
    }

    /**
     * Preview of rows another importer already parsed (bank alert emails). Same dedup, categories and flags as a
     * statement; nothing is persisted. Every row must belong to {@code accountId} and come from {@code source}.
     */
    public Preview previewParsed(UUID userId, UUID accountId, TransactionSource source, String formatId,
                                 List<ParsedRow> rows, List<RowError> errors) {
        if (!STATEMENT_SOURCES.contains(source)) {
            throw new DomainValidationException("source must be CSV, PDF or EMAIL.");
        }
        requireInrAccount(userId, accountId);
        for (ParsedRow row : rows) {
            if (!row.transaction().accountId().equals(accountId) || row.transaction().source() != source) {
                throw new IllegalArgumentException("Rows must match the preview's account and source.");
            }
        }
        return preview(userId, accountId, source, formatId, rows, errors);
    }

    public Preview previewChat(UUID userId, UUID accountId, String text) {
        AccountView account = accounts.getAccount(userId, accountId);
        ChatEntry entry = ChatEntryParser.parse(text, TimeZones.todayInIndia(clock));
        NormalizedTransaction row = new NormalizedTransaction(entry.date(), inCurrency(entry.amount(), account),
                entry.direction(), entry.description(), accountId, TransactionSource.CHAT, null);
        return preview(userId, accountId, TransactionSource.CHAT, null, List.of(new ParsedRow(1, row)), List.of());
    }

    public Preview previewManual(UUID userId, UUID accountId, List<ManualRow> rows) {
        AccountView account = accounts.getAccount(userId, accountId);
        requireRowCount(rows);
        List<ParsedRow> parsed = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            ManualRow row = rows.get(i);
            requireRow(row.date(), row.amount(), row.direction());
            parsed.add(new ParsedRow(i + 1, new NormalizedTransaction(row.date(), inCurrency(row.amount(), account),
                    row.direction(), TransactionLabels.description(row.description()), accountId,
                    TransactionSource.MANUAL, row.reference())));
        }
        return preview(userId, accountId, TransactionSource.MANUAL, null, parsed, List.of());
    }

    private Preview preview(UUID userId, UUID accountId, TransactionSource source, String formatId,
                            List<ParsedRow> parsed, List<RowError> errors) {
        Set<String> recorded = transactions.existingDedupHashes(userId,
                parsed.stream().map(row -> row.transaction().dedupHash()).toList());
        Set<String> similar = parsed.isEmpty() ? Set.of() : transactions.similarityKeys(userId, accountId,
                parsed.stream().map(row -> row.transaction().date()).min(Comparator.naturalOrder()).orElseThrow(),
                parsed.stream().map(row -> row.transaction().date()).max(Comparator.naturalOrder()).orElseThrow());
        CategorizationService.Categorizer categorizer = categorization.forUser(userId);
        Set<String> seen = new HashSet<>();
        List<PreviewRow> rows = new ArrayList<>(parsed.size());
        for (ParsedRow row : parsed) {
            NormalizedTransaction txn = row.transaction();
            String hash = txn.dedupHash();
            DuplicateStatus duplicate;
            if (hash != null && recorded.contains(hash)) {
                duplicate = DuplicateStatus.DUPLICATE;
            } else if (hash != null && !seen.add(hash)) {
                duplicate = DuplicateStatus.DUPLICATE_IN_BATCH;
            } else if (similar.contains(TransactionService.similarityKey(txn.date(), txn.direction().toKind(),
                    txn.amount().toBigDecimal()))) {
                duplicate = DuplicateStatus.POSSIBLE_DUPLICATE;
            } else {
                duplicate = DuplicateStatus.NONE;
            }
            CategorySuggestion category = categorizer.suggest(
                    new CategorizationInput(txn.description(), txn.direction(), txn.amount())).orElse(null);
            Set<InjectionFlag> flags = EnumSet.noneOf(InjectionFlag.class);
            flags.addAll(InjectionDetector.scan(txn.description()));
            flags.addAll(row.sourceFlags());
            rows.add(new PreviewRow(row.lineNumber(), txn, duplicate, category, flags));
        }
        return new Preview(formatId, accountId, source, rows, errors);
    }

    // ------------------------------------------------------------------ confirm

    /** Statement and bank-alert rows (CSV, PDF, EMAIL): requires the {@code import:run} scope at the API. */
    public ConfirmResult confirmStatement(UUID userId, IdempotencyKey key, ConfirmCommand command) {
        if (!STATEMENT_SOURCES.contains(command.source())) {
            throw new DomainValidationException("source must be CSV, PDF or EMAIL.");
        }
        requireInrAccount(userId, command.accountId());
        return confirm(userId, key, command);
    }

    /** Manual and chat rows. */
    public ConfirmResult confirmEntries(UUID userId, IdempotencyKey key, ConfirmCommand command) {
        if (!ENTRY_SOURCES.contains(command.source())) {
            throw new DomainValidationException("source must be MANUAL or CHAT.");
        }
        accounts.getAccount(userId, command.accountId());
        return confirm(userId, key, command);
    }

    /** Deliberately not transactional: each row commits on its own, so a retry can finish a partial batch. */
    private ConfirmResult confirm(UUID userId, IdempotencyKey key, ConfirmCommand command) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(key, "key");
        requireRowCount(command.rows());
        for (ConfirmRow row : command.rows()) {
            requireRow(row.date(), row.amount(), row.direction());
        }
        // The client's key covers the whole request: the same key with any other body (extra, missing or changed
        // rows, another account or source) is refused here, before a single row is posted.
        transactions.claimBatch(userId, key, requestFingerprint(command));
        CategoryRuleService.RuleSet ruleSet = rules.ruleSet(userId);
        String keyPrefix = "import:" + RequestFingerprint.of(key.value()).substring(0, 40) + ":";
        List<ConfirmedRow> results = new ArrayList<>(command.rows().size());
        for (int i = 0; i < command.rows().size(); i++) {
            results.add(confirmRow(userId, IdempotencyKey.of(keyPrefix + i), i, command, ruleSet));
        }
        return new ConfirmResult(command.accountId(), command.source(), results);
    }

    private ConfirmedRow confirmRow(UUID userId, IdempotencyKey rowKey, int index, ConfirmCommand command,
                                    CategoryRuleService.RuleSet ruleSet) {
        ConfirmRow row = command.rows().get(index);
        boolean supplied = row.category() != null && !row.category().isBlank();
        // A rule-derived category is a server-side default, not part of what the client sent, so it is kept out of
        // the row's request fingerprint: an identical retry replays even if the rules changed in between.
        String ruleCategory = supplied ? null
                : ruleSet.match(row.description()).map(CategorySuggestion::category).orElse(null);
        RecordTransaction record = new RecordTransaction(row.direction().toKind(), command.accountId(), null,
                row.amount(), row.date(), row.description(), row.category(), List.of(), List.of());
        Origin origin = new Origin(command.source(), row.reference());
        try {
            IdempotentResult<TransactionView> result =
                    transactions.record(userId, rowKey, record, origin, ruleCategory);
            return new ConfirmedRow(index, result.replayed() ? ConfirmStatus.ALREADY_CONFIRMED : ConfirmStatus.CREATED,
                    result.value().id());
        } catch (DataIntegrityViolationException conflict) {
            NormalizedTransaction normalized = new NormalizedTransaction(row.date(), row.amount(), row.direction(),
                    row.description(), command.accountId(), command.source(), row.reference());
            String hash = normalized.dedupHash();
            if (hash != null && transactions.existingDedupHashes(userId, List.of(hash)).contains(hash)) {
                return new ConfirmedRow(index, ConfirmStatus.SKIPPED_DUPLICATE, null);
            }
            throw conflict;
        }
    }

    /** Everything the client sent, in order; nothing derived at confirm time. */
    private static String requestFingerprint(ConfirmCommand command) {
        List<String> rows = new ArrayList<>(command.rows().size());
        for (ConfirmRow row : command.rows()) {
            rows.add(RequestFingerprint.of(row.date(), row.amount().toPlainString(),
                    row.amount().currency().getCurrencyCode(), row.direction(), row.description(), row.reference(),
                    row.category()));
        }
        return RequestFingerprint.of("import-confirm", command.accountId(), command.source(), rows);
    }

    // ------------------------------------------------------------------ validation

    private void requireInrAccount(UUID userId, UUID accountId) {
        AccountView account = accounts.getAccount(userId, accountId);
        if (!Money.INR.equals(account.currency())) {
            throw new DomainValidationException("Statements can only be imported into an INR account.");
        }
    }

    private static Money inCurrency(Money amount, AccountView account) {
        return Money.of(amount.toBigDecimal(), account.currency());
    }

    private static void requireRowCount(List<?> rows) {
        if (rows == null || rows.isEmpty()) {
            throw new DomainValidationException("At least one row is required.");
        }
        if (rows.size() > ImportLimits.MAX_CONFIRM_ROWS) {
            throw new DomainValidationException("At most " + ImportLimits.MAX_CONFIRM_ROWS + " rows per request.");
        }
    }

    private static void requireRow(LocalDate date, Money amount, TransactionDirection direction) {
        if (date == null || amount == null || direction == null) {
            throw new DomainValidationException("Each row needs a date, an amount and a direction.");
        }
        if (!amount.isPositive()) {
            throw new DomainValidationException("Amounts must be positive.");
        }
    }
}
