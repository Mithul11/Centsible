package com.centsible.core.importing;

import com.centsible.core.categorization.InMemoryCategoryRules;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.importing.ImportService.ConfirmCommand;
import com.centsible.core.importing.ImportService.ConfirmResult;
import com.centsible.core.importing.ImportService.ConfirmRow;
import com.centsible.core.importing.ImportService.ConfirmStatus;
import com.centsible.core.importing.ImportService.DuplicateStatus;
import com.centsible.core.importing.ImportService.Preview;
import com.centsible.core.importing.ImportService.PreviewRow;
import com.centsible.core.importing.email.AsterAlertFormat;
import com.centsible.core.importing.email.BankAlertEmailParser;
import com.centsible.core.importing.email.EmailImportService;
import com.centsible.core.importing.email.EmailImportService.EmailPreview;
import com.centsible.core.importing.email.EmailImportService.IngestSummary;
import com.centsible.core.importing.email.EmlReader;
import com.centsible.core.importing.email.KestrelAlertFormat;
import com.centsible.core.ledger.Account;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.InMemoryLedger;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.safety.InjectionFlag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Email alerts: queued only, previewed like statements, and deduplicated against CSV and PDF rows. */
class EmailImportServiceTest {

    static final List<String> SAMPLES = List.of("aster-debit-swiggy.eml", "aster-credit-salary.eml",
            "aster-emi-debit.eml", "aster-balance.eml", "aster-injection.eml", "kestrel-debit-zomato.eml",
            "kestrel-credit-imps.eml", "kestrel-emi-debit.eml", "kestrel-balance.eml", "spoofed-sender.eml");

    private final InMemoryLedger ledger = new InMemoryLedger();
    private final InMemoryCategoryRules rules = new InMemoryCategoryRules();
    private final ImportService imports = new ImportService(new StatementParsers(List.of(new AsterBankCsvParser(),
            new KestrelBankCsvParser(), new AsterBankPdfParser(), new KestrelBankPdfParser())),
            ledger.accountService, ledger.transactionService, rules.categorization(), rules.service, ledger.clock);
    private final InMemoryPendingEmails repository = new InMemoryPendingEmails();
    private final EmailImportService emails = new EmailImportService(
            new BankAlertEmailParser(List.of(new AsterAlertFormat(), new KestrelAlertFormat())),
            List.of(new AsterAlertFormat(), new KestrelAlertFormat()), repository.mock, imports, ledger.clock);

    private final UUID user = UUID.randomUUID();
    private final Account bank = ledger.givenAccount(user, AccountType.BANK);

    @Test
    void ingest_queues_alerts_once_and_never_touches_the_ledger() {
        IngestSummary first = emails.ingest(user, samples());
        IngestSummary again = emails.ingest(user, samples());

        assertThat(first).isEqualTo(new IngestSummary(9, 0, 1));
        assertThat(again).isEqualTo(new IngestSummary(0, 9, 1));
        assertThat(emails.pending(user)).hasSize(9);
        assertThat(emails.pending(UUID.randomUUID())).isEmpty();
        assertThat(ledger.transactionRows).isEmpty();
    }

    @Test
    void preview_has_transaction_alerts_only_with_body_flags_and_persists_nothing() {
        emails.ingest(user, samples());

        EmailPreview preview = emails.preview(user, bank.getId(), null);

        assertThat(preview.preview().source()).isEqualTo(TransactionSource.EMAIL);
        assertThat(preview.preview().rows()).hasSize(7).hasSameSizeAs(preview.pendingIds());
        PreviewRow injected = preview.preview().rows().stream()
                .filter(r -> "UPI600000000009".equals(r.transaction().reference())).findFirst().orElseThrow();
        assertThat(injected.flags()).contains(InjectionFlag.ROLE_MARKER, InjectionFlag.EMBEDDED_URL);
        assertThat(ledger.transactionRows).isEmpty();
    }

    @Test
    void the_same_bank_transaction_dedups_across_email_csv_and_pdf() {
        emails.ingest(user, samples());
        EmailPreview email = emails.preview(user, bank.getId(), asterTransactionIds());
        ConfirmResult confirmed = imports.confirmStatement(user, IdempotencyKey.of("email-1"),
                confirmAll(TransactionSource.EMAIL, email.preview()));
        assertThat(confirmed.count(ConfirmStatus.CREATED)).isEqualTo(4);

        Preview csv = imports.previewStatement(user, bank.getId(), StatementSamples.file(StatementSamples.ASTER_SAMPLE), null);
        StatementFile pdfFile = PdfTextExtractor.extract("a.pdf", StatementSamples.bytes("aster-demo-bank-sample.pdf"), null);
        Preview pdf = imports.previewStatement(user, bank.getId(), pdfFile, null);
        List<String> dupRefs = List.of("NEFTDEMO00000001", "UPI600000000001", "ACHDEMO0000010");
        for (Preview statement : List.of(csv, pdf)) {
            assertThat(statement.rows()).filteredOn(r -> r.transaction().reference() != null
                            && dupRefs.contains(r.transaction().reference()))
                    .hasSize(3).allSatisfy(r -> assertThat(r.duplicate()).isEqualTo(DuplicateStatus.DUPLICATE));
        }
        assertThat(pdf.source()).isEqualTo(TransactionSource.PDF);

        ConfirmResult pdfConfirm = imports.confirmStatement(user, IdempotencyKey.of("pdf-1"),
                confirmAll(TransactionSource.PDF, pdf));
        assertThat(pdfConfirm.count(ConfirmStatus.SKIPPED_DUPLICATE)).isEqualTo(3);
        assertThat(pdfConfirm.count(ConfirmStatus.CREATED)).isEqualTo(4);
        ConfirmResult csvConfirm = imports.confirmStatement(user, IdempotencyKey.of("csv-1"),
                confirmAll(TransactionSource.CSV, csv));
        assertThat(csvConfirm.count(ConfirmStatus.SKIPPED_DUPLICATE)).isEqualTo(6);
        assertThat(csvConfirm.source()).isEqualTo(TransactionSource.CSV);
        assertThat(pdfConfirm.source()).isEqualTo(TransactionSource.PDF);
    }

    @Test
    void dismissed_alerts_leave_the_pending_list() {
        emails.ingest(user, samples());
        List<UUID> ids = emails.pending(user).stream().limit(2).map(p -> p.getId()).toList();

        assertThat(emails.dismiss(user, ids)).isEqualTo(2);
        assertThat(emails.pending(user)).hasSize(7);
    }

    private List<UUID> asterTransactionIds() {
        return emails.pending(user).stream()
                .filter(p -> p.toAlert().bankId().equals("aster") && p.toAlert().isTransaction())
                .map(p -> p.getId()).toList();
    }

    private static List<com.centsible.core.importing.email.AlertEmail> samples() {
        return Stream.concat(SAMPLES.stream(), Stream.empty())
                .map(name -> EmlReader.read(resource("/emails/" + name))).toList();
    }

    static byte[] resource(String path) {
        try (var in = EmailImportServiceTest.class.getResourceAsStream(path)) {
            return in.readAllBytes();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private ConfirmCommand confirmAll(TransactionSource source, Preview preview) {
        return new ConfirmCommand(bank.getId(), source, preview.rows().stream().map(PreviewRow::transaction)
                .map(t -> new ConfirmRow(t.date(), t.amount(), t.direction(), t.description(), t.reference(), null))
                .toList());
    }
}
