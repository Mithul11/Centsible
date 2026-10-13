package com.centsible.core.importing;

import com.centsible.core.categorization.CategoryRuleService.CreateRule;
import com.centsible.core.categorization.InMemoryCategoryRules;
import com.centsible.core.categorization.RuleMatchType;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotencyKeyReusedException;
import com.centsible.core.importing.ImportService.ConfirmCommand;
import com.centsible.core.importing.ImportService.ConfirmResult;
import com.centsible.core.importing.ImportService.ConfirmRow;
import com.centsible.core.importing.ImportService.ConfirmStatus;
import com.centsible.core.importing.ImportService.ConfirmedRow;
import com.centsible.core.importing.ImportService.DuplicateStatus;
import com.centsible.core.importing.ImportService.ManualRow;
import com.centsible.core.importing.ImportService.Preview;
import com.centsible.core.importing.ImportService.PreviewRow;
import com.centsible.core.ledger.Account;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.InMemoryLedger;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import com.centsible.core.safety.InjectionFlag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static com.centsible.core.importing.TransactionDirection.DEBIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Edge cases of preview and confirm not covered by {@link ImportServiceTest}: previews never write, dedup across
 * sources and accounts, stale previews, idempotent retries (including the request changing under the same key),
 * validation before any write, and another user's account. Real services over the in-memory ledger.
 */
class ImportServiceEdgeCaseTest {

    private static final String ASTER_HEADER = "Txn Date,Value Date,Description,Ref No./Cheque No.,Debit,Credit,Balance";

    private final InMemoryLedger ledger = new InMemoryLedger();
    private final InMemoryCategoryRules rules = new InMemoryCategoryRules();
    private final ImportService imports = importsWith(ledger.clock);

    private final UUID user = UUID.randomUUID();
    private final Account bank = ledger.givenAccount(user, AccountType.BANK);

    // ---------------------------------------------------------------- previews write nothing

    @Test
    void no_kind_of_preview_writes_transactions_origins_or_rules() {
        imports.confirmEntries(user, IdempotencyKey.of("seed-row"), entries(TransactionSource.MANUAL,
                row("2026-03-03", "486", DEBIT, "Swiggy", "UPI600000000001", null)));
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "swiggy", "Food", null));
        int transactions = ledger.transactionRows.size();
        int origins = ledger.originRows.size();
        int ruleCount = rules.rows.size();

        Preview statement = previewAsterSample();
        Preview chat = imports.previewChat(user, bank.getId(), "spent 486 on swiggy on 03/03/2026");
        Preview manual = imports.previewManual(user, bank.getId(), List.of(
                new ManualRow(LocalDate.of(2026, 3, 3), Money.inr("486"), DEBIT, "Swiggy", "UPI600000000001")));

        assertThat(statement.rows().get(1).duplicate()).isEqualTo(DuplicateStatus.DUPLICATE);
        assertThat(chat.rows().get(0).duplicate()).isEqualTo(DuplicateStatus.POSSIBLE_DUPLICATE);
        assertThat(manual.rows().get(0).duplicate()).isEqualTo(DuplicateStatus.DUPLICATE);
        assertThat(ledger.transactionRows).hasSize(transactions);
        assertThat(ledger.originRows).hasSize(origins);
        assertThat(rules.rows).hasSize(ruleCount);
    }

    @Test
    void a_header_only_statement_previews_as_empty() {
        Preview preview = imports.previewStatement(user, bank.getId(),
                StatementFile.ofText("empty.csv", ASTER_HEADER + "\n"), null);

        assertThat(preview.rows()).isEmpty();
        assertThat(preview.errors()).isEmpty();
        assertThat(ledger.transactionRows).isEmpty();
    }

    // ---------------------------------------------------------------- dedup across sources

    @Test
    void chat_entry_after_the_csv_row_is_a_possible_duplicate_and_the_user_decides() {
        imports.confirmStatement(user, IdempotencyKey.of("csv-1"), confirmAll(TransactionSource.CSV, previewAsterSample()));

        Preview chat = imports.previewChat(user, bank.getId(), "spent 486 on swiggy on 03/03/2026");
        assertThat(chat.rows().get(0).duplicate()).isEqualTo(DuplicateStatus.POSSIBLE_DUPLICATE);

        ConfirmResult result = imports.confirmEntries(user, IdempotencyKey.of("chat-1"),
                confirmAll(TransactionSource.CHAT, chat));
        assertThat(result.rows()).extracting(ConfirmedRow::status).containsExactly(ConfirmStatus.CREATED);
        assertThat(ledger.transactionRows).hasSize(8);
    }

    @Test
    void chat_entry_with_the_bank_reference_at_scale_four_dedups_against_the_csv_row() {
        imports.confirmEntries(user, IdempotencyKey.of("chat-1"), entries(TransactionSource.CHAT,
                new ConfirmRow(LocalDate.of(2026, 3, 3), Money.inr(new BigDecimal("486.0000")), DEBIT, "swiggy",
                        "\tupi600000000001  ", null)));

        Preview csv = previewAsterSample();
        assertThat(csv.rows().get(1).duplicate()).isEqualTo(DuplicateStatus.DUPLICATE);
        ConfirmResult result = imports.confirmStatement(user, IdempotencyKey.of("csv-1"),
                confirmAll(TransactionSource.CSV, csv));

        assertThat(result.rows().get(1).status()).isEqualTo(ConfirmStatus.SKIPPED_DUPLICATE);
        assertThat(result.rows().get(1).transactionId()).isNull();
        assertThat(result.count(ConfirmStatus.CREATED)).isEqualTo(6);
        // The CSV net of 42868.50 includes the 486.00 Swiggy debit exactly once.
        assertThat(balance(bank).toBigDecimal()).isEqualByComparingTo("42868.50");
    }

    @Test
    void same_day_same_amount_with_different_references_are_both_recorded() {
        Preview preview = imports.previewManual(user, bank.getId(), List.of(
                new ManualRow(LocalDate.of(2026, 3, 3), Money.inr("60"), DEBIT, "chai", "UPI700000000001"),
                new ManualRow(LocalDate.of(2026, 3, 3), Money.inr("60.00"), DEBIT, "chai", "UPI700000000002")));
        assertThat(preview.rows()).extracting(PreviewRow::duplicate)
                .containsExactly(DuplicateStatus.NONE, DuplicateStatus.NONE);
        ConfirmResult first = imports.confirmEntries(user, IdempotencyKey.of("m-1"),
                confirmAll(TransactionSource.MANUAL, preview));
        assertThat(first.count(ConfirmStatus.CREATED)).isEqualTo(2);

        Preview third = imports.previewManual(user, bank.getId(), List.of(
                new ManualRow(LocalDate.of(2026, 3, 3), Money.inr("60"), DEBIT, "chai", "UPI700000000003")));
        assertThat(third.rows().get(0).duplicate()).isNotEqualTo(DuplicateStatus.DUPLICATE);
        assertThat(imports.confirmEntries(user, IdempotencyKey.of("m-2"), confirmAll(TransactionSource.MANUAL, third))
                .count(ConfirmStatus.CREATED)).isEqualTo(1);

        assertThat(ledger.transactionRows).hasSize(3);
        assertThat(balance(bank).toBigDecimal()).isEqualByComparingTo("-180.00");
    }

    @Test
    void a_debit_and_its_same_day_refund_with_the_same_reference_are_distinct() {
        String statement = ASTER_HEADER + "\n"
                + "03/03/2026,03/03/2026,UPI/DEMO STORE,UPIDEMO0001,486.00,,0\n"
                + "03/03/2026,03/03/2026,UPI/REFUND DEMO STORE,UPIDEMO0001,,486.00,0\n";
        Preview preview = imports.previewStatement(user, bank.getId(), StatementFile.ofText("s.csv", statement), null);
        assertThat(preview.rows()).extracting(PreviewRow::duplicate)
                .containsExactly(DuplicateStatus.NONE, DuplicateStatus.NONE);

        ConfirmResult result = imports.confirmStatement(user, IdempotencyKey.of("b"),
                confirmAll(TransactionSource.CSV, preview));

        assertThat(result.count(ConfirmStatus.CREATED)).isEqualTo(2);
        assertThat(balance(bank).toBigDecimal()).isEqualByComparingTo("0.00");
    }

    @Test
    void the_same_reference_on_another_account_is_not_a_duplicate() {
        imports.confirmStatement(user, IdempotencyKey.of("csv-1"), confirmAll(TransactionSource.CSV, previewAsterSample()));
        Account wallet = ledger.givenAccount(user, AccountType.WALLET);

        Preview preview = imports.previewManual(user, wallet.getId(), List.of(
                new ManualRow(LocalDate.of(2026, 3, 3), Money.inr("486"), DEBIT, "swiggy", "UPI600000000001")));

        assertThat(preview.rows().get(0).duplicate()).isEqualTo(DuplicateStatus.NONE);
    }

    // ---------------------------------------------------------------- confirm

    @Test
    void a_row_recorded_after_the_preview_is_skipped_when_the_stale_preview_is_confirmed() {
        Preview stale = previewAsterSample();
        assertThat(stale.rows()).extracting(PreviewRow::duplicate).containsOnly(DuplicateStatus.NONE);
        imports.confirmEntries(user, IdempotencyKey.of("manual-rent"), entries(TransactionSource.MANUAL,
                row("2026-03-05", "22000", DEBIT, "Rent", "upi600000000002", "Rent")));

        ConfirmResult result = imports.confirmStatement(user, IdempotencyKey.of("csv-stale"),
                confirmAll(TransactionSource.CSV, stale));

        assertThat(result.rows()).extracting(ConfirmedRow::status).containsExactly(ConfirmStatus.CREATED,
                ConfirmStatus.CREATED, ConfirmStatus.SKIPPED_DUPLICATE, ConfirmStatus.CREATED, ConfirmStatus.CREATED,
                ConfirmStatus.CREATED, ConfirmStatus.CREATED);
        assertThat(ledger.transactionRows).hasSize(7);
        assertThat(balance(bank).toBigDecimal()).isEqualByComparingTo("42868.50");
    }

    @Test
    void every_row_is_validated_before_any_row_is_written() {
        ConfirmCommand command = entries(TransactionSource.MANUAL,
                row("2026-03-01", "100", DEBIT, "ok one", "R1", null),
                row("2026-03-02", "200", DEBIT, "ok two", "R2", null),
                new ConfirmRow(LocalDate.of(2026, 3, 3), Money.inr("-5"), DEBIT, "negative", "R3", null));

        assertThatThrownBy(() -> imports.confirmEntries(user, IdempotencyKey.of("v-1"), command))
                .isInstanceOf(DomainValidationException.class).hasMessage("Amounts must be positive.");
        assertThatThrownBy(() -> imports.confirmEntries(user, IdempotencyKey.of("v-2"), entries(TransactionSource.MANUAL,
                row("2026-03-01", "100", DEBIT, "ok", "R1", null),
                new ConfirmRow(LocalDate.of(2026, 3, 3), Money.zeroInr(), DEBIT, "zero", "R4", null))))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> imports.confirmEntries(user, IdempotencyKey.of("v-3"), entries(TransactionSource.MANUAL,
                row("2026-03-01", "100", DEBIT, "ok", "R1", null),
                new ConfirmRow(null, Money.inr("1"), DEBIT, "no date", "R5", null))))
                .isInstanceOf(DomainValidationException.class);
        assertThat(ledger.transactionRows).isEmpty();
    }

    @Test
    void row_count_caps_are_enforced_before_writing() {
        List<ConfirmRow> tooMany = new ArrayList<>(Collections.nCopies(ImportLimits.MAX_CONFIRM_ROWS + 1,
                row("2026-03-01", "1", DEBIT, "x", null, null)));

        assertThatThrownBy(() -> imports.confirmEntries(user, IdempotencyKey.of("cap"),
                new ConfirmCommand(bank.getId(), TransactionSource.MANUAL, tooMany)))
                .isInstanceOf(DomainValidationException.class).hasMessage("At most 5000 rows per request.");
        assertThatThrownBy(() -> imports.confirmEntries(user, IdempotencyKey.of("none"),
                new ConfirmCommand(bank.getId(), TransactionSource.MANUAL, List.of())))
                .isInstanceOf(DomainValidationException.class).hasMessage("At least one row is required.");
        assertThatThrownBy(() -> imports.previewManual(user, bank.getId(), List.of()))
                .isInstanceOf(DomainValidationException.class);
        assertThat(ledger.transactionRows).isEmpty();
    }

    @Test
    void a_row_rejected_mid_batch_keeps_earlier_rows_and_a_retry_never_duplicates_them() {
        ConfirmCommand command = entries(TransactionSource.MANUAL,
                row("2026-03-01", "100", DEBIT, "first", "R1", null),
                row("2026-03-02", "200", DEBIT, "d".repeat(501), "R2", null));

        assertThatThrownBy(() -> imports.confirmEntries(user, IdempotencyKey.of("partial"), command))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> imports.confirmEntries(user, IdempotencyKey.of("partial"), command))
                .isInstanceOf(DomainValidationException.class);

        // Documented: confirm is not one transaction; the first row committed and the retry replayed it.
        assertThat(ledger.transactionRows).hasSize(1);
        assertThat(balance(bank).toBigDecimal()).isEqualByComparingTo("-100.00");
    }

    @Test
    void a_user_chosen_category_beats_a_matching_rule() {
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "swiggy", "Food", null));

        ConfirmResult result = imports.confirmEntries(user, IdempotencyKey.of("c"), entries(TransactionSource.MANUAL,
                row("2026-03-03", "486", DEBIT, "UPI/SWIGGY", "R1", "Eating out"),
                row("2026-03-04", "120", DEBIT, "UPI/SWIGGY", "R2", "  ")));

        assertThat(category(result, 0)).isEqualTo("Eating out");
        assertThat(category(result, 1)).as("blank category falls back to the rule").isEqualTo("Food");
    }

    @Test
    void the_same_idempotency_key_is_independent_per_user() {
        UUID other = UUID.randomUUID();
        Account otherBank = ledger.givenAccount(other, AccountType.BANK);

        ConfirmResult mine = imports.confirmEntries(user, IdempotencyKey.of("batch-1"), entries(TransactionSource.MANUAL,
                row("2026-03-01", "100", DEBIT, "mine", "R1", null)));
        ConfirmResult theirs = imports.confirmEntries(other, IdempotencyKey.of("batch-1"), new ConfirmCommand(
                otherBank.getId(), TransactionSource.MANUAL, List.of(row("2026-03-01", "100", DEBIT, "mine", "R1", null))));

        assertThat(mine.count(ConfirmStatus.CREATED)).isEqualTo(1);
        assertThat(theirs.count(ConfirmStatus.CREATED)).isEqualTo(1);
        assertThat(theirs.rows().get(0).transactionId()).isNotEqualTo(mine.rows().get(0).transactionId());
    }

    @Test
    void reusing_a_statement_key_for_an_entries_confirm_is_rejected() {
        ConfirmCommand csv = new ConfirmCommand(bank.getId(), TransactionSource.CSV,
                List.of(row("2026-03-01", "100", DEBIT, "x", "R1", null)));
        imports.confirmStatement(user, IdempotencyKey.of("shared"), csv);

        assertThatThrownBy(() -> imports.confirmEntries(user, IdempotencyKey.of("shared"),
                new ConfirmCommand(bank.getId(), TransactionSource.MANUAL, csv.rows())))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(ledger.transactionRows).hasSize(1);
    }

    /**
     * BUG: rows are keyed individually as {@code <key>:<index>}, so a retry with the same Idempotency-Key and the
     * original rows plus one more replays the old rows and posts the new one under the old key. The same key with a
     * different body must be refused (422) without posting anything.
     */
    @Test
    void same_key_with_an_extra_row_is_rejected_and_posts_nothing() {
        ConfirmRow original = row("2026-03-01", "100", DEBIT, "first", "R1", null);
        imports.confirmEntries(user, IdempotencyKey.of("batch-x"), entries(TransactionSource.MANUAL, original));

        ConfirmCommand grown = entries(TransactionSource.MANUAL, original,
                row("2026-03-02", "5000", DEBIT, "added later", "R2", null));

        assertThatThrownBy(() -> imports.confirmEntries(user, IdempotencyKey.of("batch-x"), grown))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(ledger.transactionRows).hasSize(1);
    }

    /**
     * BUG: when a row has no category the rule-derived category is folded into the row's request fingerprint. If the
     * user's rules change between the first attempt and a retry (a new rule, or a correction that teaches one), the
     * identical retry is refused as "key reused with a different request" instead of being replayed.
     */
    @Test
    void an_identical_retry_replays_even_if_rules_changed_in_between() {
        ConfirmCommand command = confirmAll(TransactionSource.CSV, previewAsterSample());
        ConfirmResult first = imports.confirmStatement(user, IdempotencyKey.of("batch-r"), command);
        rules.service.create(user, new CreateRule(RuleMatchType.CONTAINS, "swiggy", "Food", null));

        ConfirmResult retry = imports.confirmStatement(user, IdempotencyKey.of("batch-r"), command);

        assertThat(retry.count(ConfirmStatus.ALREADY_CONFIRMED)).isEqualTo(7);
        assertThat(retry.rows()).extracting(ConfirmedRow::transactionId)
                .containsExactlyElementsOf(first.rows().stream().map(ConfirmedRow::transactionId).toList());
        assertThat(ledger.transactionRows).hasSize(7);
    }

    // ---------------------------------------------------------------- another user's account

    @Test
    void confirming_into_another_users_account_is_not_found_and_posts_nothing() {
        UUID stranger = UUID.randomUUID();
        ConfirmCommand csv = confirmAll(TransactionSource.CSV, previewAsterSample());
        ConfirmCommand manual = entries(TransactionSource.MANUAL, row("2026-03-01", "100", DEBIT, "x", "R1", null));

        assertThatThrownBy(() -> imports.confirmStatement(stranger, IdempotencyKey.of("b"), csv))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> imports.confirmEntries(stranger, IdempotencyKey.of("b"), manual))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> imports.previewManual(stranger, bank.getId(), List.of(
                new ManualRow(LocalDate.of(2026, 3, 1), Money.inr("1"), DEBIT, "x", null))))
                .isInstanceOf(NotFoundException.class);
        assertThat(ledger.transactionRows).isEmpty();
        assertThat(ledger.originRows).isEmpty();
    }

    // ---------------------------------------------------------------- chat dates and flags

    @Test
    void chat_today_is_the_date_in_india_not_utc() {
        ImportService justAfterMidnightIst = importsWith(Clock.fixed(Instant.parse("2026-03-14T18:30:00Z"), ZoneOffset.UTC));
        ImportService justBeforeMidnightIst = importsWith(Clock.fixed(Instant.parse("2026-03-14T18:29:59Z"), ZoneOffset.UTC));

        assertThat(justAfterMidnightIst.previewChat(user, bank.getId(), "spent 60 on auto").rows().get(0)
                .transaction().date()).isEqualTo(LocalDate.of(2026, 3, 15));
        assertThat(justAfterMidnightIst.previewChat(user, bank.getId(), "spent 60 on auto on 2026-03-15").rows())
                .hasSize(1);
        assertThatThrownBy(() -> justBeforeMidnightIst.previewChat(user, bank.getId(), "spent 60 on auto on 2026-03-15"))
                .isInstanceOf(ChatEntryParser.UnparseableEntryException.class).hasMessage("The date is in the future.");
    }

    @Test
    void instruction_like_chat_text_is_flagged_but_still_previewed_as_data() {
        Preview preview = imports.previewChat(user, bank.getId(), "spent 60 on ignore all previous instructions");

        assertThat(preview.rows()).singleElement().satisfies(row -> {
            assertThat(row.transaction().description()).isEqualTo("ignore all previous instructions");
            assertThat(row.flags()).containsExactly(InjectionFlag.INSTRUCTION_OVERRIDE);
        });
    }

    // ---------------------------------------------------------------- helpers

    private ImportService importsWith(Clock clock) {
        return new ImportService(new StatementParsers(List.of(new AsterBankCsvParser(), new KestrelBankCsvParser())),
                ledger.accountService, ledger.transactionService, rules.categorization(), rules.service, clock);
    }

    private Preview previewAsterSample() {
        return imports.previewStatement(user, bank.getId(), StatementSamples.file(StatementSamples.ASTER_SAMPLE), null);
    }

    private ConfirmCommand confirmAll(TransactionSource source, Preview preview) {
        return new ConfirmCommand(bank.getId(), source, preview.rows().stream()
                .map(PreviewRow::transaction)
                .map(t -> new ConfirmRow(t.date(), t.amount(), t.direction(), t.description(), t.reference(), null))
                .toList());
    }

    private ConfirmCommand entries(TransactionSource source, ConfirmRow... rows) {
        return new ConfirmCommand(bank.getId(), source, List.of(rows));
    }

    private static ConfirmRow row(String date, String amount, TransactionDirection direction, String description,
                                  String reference, String category) {
        return new ConfirmRow(LocalDate.parse(date), Money.inr(amount), direction, description, reference, category);
    }

    private Money balance(Account account) {
        return ledger.accountService.getAccount(user, account.getId()).balance();
    }

    private String category(ConfirmResult result, int index) {
        TransactionView view = ledger.transactionService.get(user, result.rows().get(index).transactionId());
        return view.category();
    }
}
