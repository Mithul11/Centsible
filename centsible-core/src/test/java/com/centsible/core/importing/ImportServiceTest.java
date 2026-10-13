package com.centsible.core.importing;

import com.centsible.core.categorization.CategoryCorrectionService;
import com.centsible.core.categorization.CategoryRuleService.CreateRule;
import com.centsible.core.categorization.CategorySuggestion;
import com.centsible.core.categorization.InMemoryCategoryRules;
import com.centsible.core.categorization.RuleMatchType;
import com.centsible.core.categorization.RuleOrigin;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotencyKeyReusedException;
import com.centsible.core.importing.ChatEntryParser.UnparseableEntryException;
import com.centsible.core.importing.ImportService.ConfirmCommand;
import com.centsible.core.importing.ImportService.ConfirmResult;
import com.centsible.core.importing.ImportService.ConfirmRow;
import com.centsible.core.importing.ImportService.ConfirmStatus;
import com.centsible.core.importing.ImportService.DuplicateStatus;
import com.centsible.core.importing.ImportService.ManualRow;
import com.centsible.core.importing.ImportService.Preview;
import com.centsible.core.importing.ImportService.PreviewRow;
import com.centsible.core.ledger.Account;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.InMemoryLedger;
import com.centsible.core.ledger.TransactionOrigin;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import com.centsible.core.safety.InjectionFlag;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static com.centsible.core.importing.TransactionDirection.CREDIT;
import static com.centsible.core.importing.TransactionDirection.DEBIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImportServiceTest {

    private final InMemoryLedger ledger = new InMemoryLedger();
    private final InMemoryCategoryRules rules = new InMemoryCategoryRules();
    private final ImportService imports = new ImportService(
            new StatementParsers(List.of(new AsterBankCsvParser(), new KestrelBankCsvParser())),
            ledger.accountService, ledger.transactionService, rules.categorization(), rules.service, ledger.clock);

    private final UUID user = UUID.randomUUID();
    private final Account bank = ledger.givenAccount(user, AccountType.BANK);

    // ---------------------------------------------------------------- preview

    @Test
    void statement_preview_reports_rows_and_persists_nothing() {
        Preview preview = previewAster();

        assertThat(preview.formatId()).isEqualTo("aster-csv");
        assertThat(preview.source()).isEqualTo(TransactionSource.CSV);
        assertThat(preview.rows()).hasSize(7).allSatisfy(row -> {
            assertThat(row.duplicate()).isEqualTo(DuplicateStatus.NONE);
            assertThat(row.flags()).isEmpty();
        });
        assertThat(ledger.transactionRows).isEmpty();
        assertThat(ledger.originRows).isEmpty();
    }

    @Test
    void preview_suggests_categories_from_the_users_rules() {
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "swiggy", "Food", null));

        Preview preview = previewAster();

        assertThat(preview.rows().get(1).suggestedCategory())
                .extracting(CategorySuggestion::category, CategorySuggestion::source)
                .containsExactly("Food", CategorySuggestion.Source.RULE);
        assertThat(preview.rows().get(0).suggestedCategory()).isNull();
    }

    @Test
    void preview_of_another_users_account_is_not_found() {
        UUID stranger = UUID.randomUUID();
        StatementFile file = StatementSamples.file(StatementSamples.ASTER_SAMPLE);

        assertThatThrownBy(() -> imports.previewStatement(stranger, bank.getId(), file, null))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> imports.previewChat(stranger, bank.getId(), "spent 60 on auto"))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void injection_like_rows_are_flagged_in_preview_and_stored_on_confirm() {
        Preview preview = imports.previewStatement(user, bank.getId(),
                StatementSamples.file(StatementSamples.ASTER_MALFORMED), null);

        assertThat(preview.errors()).hasSize(7);
        PreviewRow suspicious = preview.rows().get(1);
        assertThat(suspicious.lineNumber()).isEqualTo(11);
        assertThat(suspicious.flags()).contains(InjectionFlag.INSTRUCTION_OVERRIDE, InjectionFlag.ACTION_REQUEST);

        ConfirmResult result = imports.confirmStatement(user, IdempotencyKey.of("batch-flags"),
                confirmCommand(TransactionSource.CSV, preview));
        TransactionOrigin origin = ledger.originRows.get(result.rows().get(1).transactionId());
        assertThat(origin.getInjectionFlags()).isEqualTo("ACTION_REQUEST,INSTRUCTION_OVERRIDE");
        assertThat(ledger.originRows.get(result.rows().get(0).transactionId()).getInjectionFlags()).isNull();
    }

    @Test
    void chat_preview_parses_one_row() {
        Preview preview = imports.previewChat(user, bank.getId(), "paid 1,200 for groceries yesterday");

        assertThat(preview.rows()).singleElement().satisfies(row -> assertThat(row.transaction()).isEqualTo(
                new NormalizedTransaction(LocalDate.of(2026, 3, 14), Money.inr("1200"), DEBIT, "groceries",
                        bank.getId(), TransactionSource.CHAT, null)));
        assertThatThrownBy(() -> imports.previewChat(user, bank.getId(), "spent 60"))
                .isInstanceOf(UnparseableEntryException.class);
        assertThat(ledger.transactionRows).isEmpty();
    }

    // ---------------------------------------------------------------- confirm

    @Test
    void confirm_records_every_row_with_its_source_and_is_idempotent() {
        Preview preview = previewAster();
        ConfirmCommand command = confirmCommand(TransactionSource.CSV, preview);

        ConfirmResult first = imports.confirmStatement(user, IdempotencyKey.of("batch-1"), command);
        ConfirmResult retry = imports.confirmStatement(user, IdempotencyKey.of("batch-1"), command);

        assertThat(first.count(ConfirmStatus.CREATED)).isEqualTo(7);
        assertThat(retry.count(ConfirmStatus.ALREADY_CONFIRMED)).isEqualTo(7);
        assertThat(retry.rows()).extracting(ImportService.ConfirmedRow::transactionId)
                .containsExactlyElementsOf(first.rows().stream().map(ImportService.ConfirmedRow::transactionId).toList());
        assertThat(ledger.transactionRows).hasSize(7);
        assertThat(ledger.originRows.values()).extracting(TransactionOrigin::getSource)
                .containsOnly(TransactionSource.CSV);
        // Credits 85000 + 120 = 85120.00; debits 486 + 22000 + 12450 + 2315.50 + 5000 = 42251.50; net 42868.50.
        assertThat(ledger.accountService.getAccount(user, bank.getId()).balance()).isEqualTo(Money.inr("42868.50"));

        // Same key, different rows: refused rather than silently recording something else.
        ConfirmCommand changed = new ConfirmCommand(bank.getId(), TransactionSource.CSV, List.of(
                new ConfirmRow(LocalDate.of(2026, 3, 1), Money.inr("1"), DEBIT, "different", "X1", null)));
        assertThatThrownBy(() -> imports.confirmStatement(user, IdempotencyKey.of("batch-1"), changed))
                .isInstanceOf(IdempotencyKeyReusedException.class);
    }

    @Test
    void reimporting_the_same_statement_with_a_new_key_skips_every_referenced_row() {
        Preview preview = previewAster();
        imports.confirmStatement(user, IdempotencyKey.of("batch-1"), confirmCommand(TransactionSource.CSV, preview));

        Preview again = previewAster();
        assertThat(again.rows()).extracting(PreviewRow::duplicate).containsExactly(DuplicateStatus.DUPLICATE,
                DuplicateStatus.DUPLICATE, DuplicateStatus.DUPLICATE, DuplicateStatus.DUPLICATE,
                DuplicateStatus.POSSIBLE_DUPLICATE, DuplicateStatus.DUPLICATE, DuplicateStatus.DUPLICATE);

        ConfirmResult second = imports.confirmStatement(user, IdempotencyKey.of("batch-2"),
                confirmCommand(TransactionSource.CSV, again));
        assertThat(second.count(ConfirmStatus.SKIPPED_DUPLICATE)).isEqualTo(6);
        // The row without a reference cannot be deduplicated automatically: the preview warned, the user confirmed.
        assertThat(second.count(ConfirmStatus.CREATED)).isEqualTo(1);
        assertThat(ledger.transactionRows).hasSize(8);
    }

    @Test
    void manual_entry_with_the_bank_reference_dedups_against_the_csv_row() {
        imports.confirmEntries(user, IdempotencyKey.of("manual-1"), new ConfirmCommand(bank.getId(),
                TransactionSource.MANUAL, List.of(new ConfirmRow(LocalDate.of(2026, 3, 3), Money.inr("486.0"), DEBIT,
                "Swiggy dinner", " upi600000000001 ", "Food"))));

        Preview preview = previewAster();
        assertThat(preview.rows().get(1).duplicate()).isEqualTo(DuplicateStatus.DUPLICATE);

        ConfirmResult result = imports.confirmStatement(user, IdempotencyKey.of("csv-1"),
                confirmCommand(TransactionSource.CSV, preview));
        assertThat(result.rows().get(1).status()).isEqualTo(ConfirmStatus.SKIPPED_DUPLICATE);
        assertThat(result.count(ConfirmStatus.CREATED)).isEqualTo(6);
        assertThat(ledger.transactionRows).hasSize(7);
    }

    @Test
    void manual_entry_without_a_reference_is_a_possible_duplicate_in_either_order() {
        imports.confirmEntries(user, IdempotencyKey.of("chat-1"), new ConfirmCommand(bank.getId(),
                TransactionSource.CHAT, List.of(new ConfirmRow(LocalDate.of(2026, 3, 12), Money.inr("2315.50"), DEBIT,
                "groceries", null, null))));
        assertThat(previewAster().rows().get(4).duplicate()).isEqualTo(DuplicateStatus.POSSIBLE_DUPLICATE);

        UUID wallet = ledger.givenAccount(user, AccountType.WALLET).getId();
        Preview manual = imports.previewManual(user, wallet, List.of(
                new ManualRow(LocalDate.of(2026, 3, 12), Money.inr("2315.5"), DEBIT, "groceries", null)));
        assertThat(manual.rows().get(0).duplicate()).as("different account").isEqualTo(DuplicateStatus.NONE);
        Preview sameAccount = imports.previewManual(user, bank.getId(), List.of(
                new ManualRow(LocalDate.of(2026, 3, 12), Money.inr("2315.5"), DEBIT, "groceries", null),
                new ManualRow(LocalDate.of(2026, 3, 12), Money.inr("2315.5"), CREDIT, "refund", null)));
        assertThat(sameAccount.rows()).extracting(PreviewRow::duplicate)
                .containsExactly(DuplicateStatus.POSSIBLE_DUPLICATE, DuplicateStatus.NONE);
    }

    @Test
    void duplicate_rows_within_one_input_are_flagged_and_skipped() {
        List<ManualRow> rows = List.of(
                new ManualRow(LocalDate.of(2026, 3, 1), Money.inr("99"), DEBIT, "spotify", "SUB-1"),
                new ManualRow(LocalDate.of(2026, 3, 1), Money.inr("99.00"), DEBIT, "spotify again", "sub-1"));
        Preview preview = imports.previewManual(user, bank.getId(), rows);
        assertThat(preview.rows()).extracting(PreviewRow::duplicate)
                .containsExactly(DuplicateStatus.NONE, DuplicateStatus.DUPLICATE_IN_BATCH);

        ConfirmResult result = imports.confirmEntries(user, IdempotencyKey.of("m-2"),
                confirmCommand(TransactionSource.MANUAL, preview));
        assertThat(result.rows()).extracting(ImportService.ConfirmedRow::status)
                .containsExactly(ConfirmStatus.CREATED, ConfirmStatus.SKIPPED_DUPLICATE);
        assertThat(ledger.transactionRows).hasSize(1);
    }

    @Test
    void confirm_applies_rules_when_no_category_is_given_and_checks_the_source() {
        rules.service.create(user, new CreateRule(null, "northwind", "Loan EMI", null));
        ConfirmResult result = imports.confirmStatement(user, IdempotencyKey.of("b"),
                confirmCommand(TransactionSource.CSV, previewAster()));

        TransactionView emi = ledger.transactionService.get(user, result.rows().get(3).transactionId());
        assertThat(emi.category()).isEqualTo("Loan EMI");
        assertThatThrownBy(() -> imports.confirmEntries(user, IdempotencyKey.of("c"),
                new ConfirmCommand(bank.getId(), TransactionSource.CSV, List.of())))
                .hasMessage("source must be MANUAL or CHAT.");
    }

    // ---------------------------------------------------------------- correction creates a rule

    @Test
    void correcting_a_category_creates_a_rule_used_by_the_next_import() {
        ConfirmResult result = imports.confirmStatement(user, IdempotencyKey.of("b1"),
                confirmCommand(TransactionSource.CSV, previewAster()));
        UUID swiggyOrder = result.rows().get(1).transactionId();
        CategoryCorrectionService corrections = new CategoryCorrectionService(ledger.transactionService, rules.service);

        CategoryCorrectionService.Correction correction = corrections.correct(user, swiggyOrder,
                ledger.transactionService.get(user, swiggyOrder).version(), "Food delivery", true);

        assertThat(correction.transaction().category()).isEqualTo("Food delivery");
        assertThat(correction.rule().pattern()).isEqualTo("SWIGGY");
        assertThat(correction.rule().origin()).isEqualTo(RuleOrigin.CORRECTION);
        Preview next = imports.previewChat(user, bank.getId(), "spent 300 on swiggy");
        assertThat(next.rows().get(0).suggestedCategory().category()).isEqualTo("Food delivery");
    }

    private Preview previewAster() {
        return imports.previewStatement(user, bank.getId(), StatementSamples.file(StatementSamples.ASTER_SAMPLE), null);
    }

    private ConfirmCommand confirmCommand(TransactionSource source, Preview preview) {
        return new ConfirmCommand(bank.getId(), source, preview.rows().stream()
                .map(PreviewRow::transaction)
                .map(t -> new ConfirmRow(t.date(), t.amount(), t.direction(), t.description(), t.reference(), null))
                .toList());
    }
}
