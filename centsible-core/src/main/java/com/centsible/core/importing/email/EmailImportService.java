package com.centsible.core.importing.email;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.RequestFingerprint;
import com.centsible.core.importing.ImportLimits;
import com.centsible.core.importing.ImportService;
import com.centsible.core.importing.ImportService.Preview;
import com.centsible.core.importing.ParseResult.ParsedRow;
import com.centsible.core.ledger.TransactionSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Bank alert emails as a preview-only import source. {@link #ingest} parses fetched emails and queues the alerts
 * as {@link PendingEmailImport}s; it never records anything in the ledger. The user previews pending alerts
 * against one of their accounts (same dedup, categories and flags as a statement) and confirms through the normal
 * statement confirm with source EMAIL, or dismisses them.
 */
@Service
public class EmailImportService {

    public static final String FORMAT_ID = "bank-alert-email";

    private final BankAlertEmailParser parser;
    private final List<BankAlertFormat> formats;
    private final PendingEmailImportRepository pending;
    private final ImportService imports;
    private final Clock clock;

    public EmailImportService(BankAlertEmailParser parser, List<BankAlertFormat> formats,
                              PendingEmailImportRepository pending, ImportService imports, Clock clock) {
        this.parser = parser;
        this.formats = List.copyOf(formats);
        this.pending = pending;
        this.imports = imports;
        this.clock = clock;
    }

    /** Counts only; never email content. */
    public record IngestSummary(int queued, int alreadyQueued, int unreadable) {
    }

    /** @param pendingIds the pending import behind each preview row, in the same order */
    public record EmailPreview(Preview preview, List<UUID> pendingIds) {
    }

    public List<String> senderDomains() {
        return formats.stream().map(BankAlertFormat::senderDomain).sorted().toList();
    }

    @Transactional
    public IngestSummary ingest(UUID userId, List<AlertEmail> emails) {
        int queued = 0;
        int known = 0;
        int unreadable = 0;
        Set<String> seen = new HashSet<>();
        for (AlertEmail email : emails) {
            String key = RequestFingerprint.of("gmail-message", email.messageId());
            if (!seen.add(key) || pending.existsByUserIdAndMessageKey(userId, key)) {
                known++;
                continue;
            }
            BankAlertEmailParser.Result result = parser.parse(email);
            if (!result.ok()) {
                unreadable++;
                continue;
            }
            pending.save(new PendingEmailImport(userId, key, result.alert(), email.receivedAt(), clock.instant()));
            queued++;
        }
        return new IngestSummary(queued, known, unreadable);
    }

    @Transactional(readOnly = true)
    public List<PendingEmailImport> pending(UUID userId) {
        return pending.findByUserIdAndStatusOrderByReceivedAtAsc(userId, PendingEmailImport.Status.PENDING);
    }

    /**
     * Previews pending transaction alerts as rows of {@code accountId}. Without ids, every pending transaction alert
     * is included; balance alerts are never rows. Nothing is persisted.
     */
    @Transactional(readOnly = true)
    public EmailPreview preview(UUID userId, UUID accountId, List<UUID> ids) {
        List<PendingEmailImport> selected = ids == null || ids.isEmpty() ? pending(userId) : load(userId, ids);
        List<ParsedRow> rows = new ArrayList<>();
        List<UUID> rowIds = new ArrayList<>();
        for (PendingEmailImport item : selected) {
            BankAlert alert = item.toAlert();
            if (!alert.isTransaction() || item.getStatus() != PendingEmailImport.Status.PENDING) {
                continue;
            }
            rows.add(new ParsedRow(rows.size() + 1, alert.toTransaction(accountId), alert.flags()));
            rowIds.add(item.getId());
        }
        Preview preview = imports.previewParsed(userId, accountId, TransactionSource.EMAIL, FORMAT_ID, rows, List.of());
        return new EmailPreview(preview, rowIds);
    }

    @Transactional
    public int dismiss(UUID userId, List<UUID> ids) {
        List<PendingEmailImport> items = load(userId, ids);
        items.forEach(PendingEmailImport::dismiss);
        return items.size();
    }

    private List<PendingEmailImport> load(UUID userId, List<UUID> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > ImportLimits.MAX_CONFIRM_ROWS) {
            throw new DomainValidationException("Pass between 1 and " + ImportLimits.MAX_CONFIRM_ROWS + " ids.");
        }
        Set<UUID> wanted = new HashSet<>(ids);
        List<PendingEmailImport> found = pending.findByUserIdAndIdIn(userId, wanted);
        if (found.size() != wanted.size()) {
            throw new NotFoundException("Pending email import");
        }
        return found;
    }
}
