package com.centsible.app.importing;

import com.centsible.app.web.InvalidRequestException;
import com.centsible.core.categorization.CategoryCorrectionService.Correction;
import com.centsible.core.categorization.CategoryRuleService.RuleView;
import com.centsible.core.categorization.CategorySuggestion;
import com.centsible.core.categorization.RuleMatchType;
import com.centsible.core.categorization.RuleOrigin;
import com.centsible.core.importing.ImportLimits;
import com.centsible.core.importing.ImportService.ConfirmResult;
import com.centsible.core.importing.ImportService.ConfirmRow;
import com.centsible.core.importing.ImportService.ConfirmStatus;
import com.centsible.core.importing.ImportService.ConfirmedRow;
import com.centsible.core.importing.ImportService.DuplicateStatus;
import com.centsible.core.importing.ImportService.ManualRow;
import com.centsible.core.importing.ImportService.Preview;
import com.centsible.core.importing.ImportService.PreviewRow;
import com.centsible.core.importing.NormalizedTransaction;
import com.centsible.core.importing.ParseResult.RowError;
import com.centsible.core.importing.StatementParser;
import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.ledger.LedgerLimits;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.money.Money;
import com.centsible.core.safety.InjectionFlag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Request and response records for the import and categorization endpoints. Amounts are decimal strings, never
 * JSON numbers. Descriptions in responses are the untrusted text exactly as imported; clients must render them
 * as text, and anything exporting them to CSV must neutralise leading {@code = + - @}.
 */
public final class ImportDtos {

    /** Positive, up to 12 integer digits and 2 decimals (rupees and paise). */
    static final String ROW_AMOUNT_PATTERN = "^\\d{1," + LedgerLimits.MAX_REQUEST_AMOUNT_INTEGER_DIGITS + "}(\\.\\d{1,2})?$";
    private static final String AMOUNT_MESSAGE = "must be a positive decimal string with at most 2 decimal places";

    private ImportDtos() {
    }

    // ------------------------------------------------------------------ requests

    public record ChatPreviewRequest(@NotNull UUID accountId,
                                     @NotBlank @Size(max = ImportLimits.MAX_CHAT_LENGTH) String text) {
    }

    public record ManualRowRequest(@NotNull LocalDate date,
                                   @NotBlank @Pattern(regexp = ROW_AMOUNT_PATTERN, message = AMOUNT_MESSAGE) String amount,
                                   @NotNull TransactionDirection direction,
                                   @NotBlank @Size(max = 500) String description,
                                   @Size(max = 100) String reference) {
    }

    public record ManualPreviewRequest(@NotNull UUID accountId,
                                       @NotEmpty @Size(max = ImportLimits.MAX_CONFIRM_ROWS)
                                       List<@Valid @NotNull ManualRowRequest> rows) {
    }

    /** One row as returned by the preview; the client may change {@code category} or drop the row. */
    public record ConfirmRowRequest(@NotNull LocalDate date,
                                    @NotBlank @Pattern(regexp = ROW_AMOUNT_PATTERN, message = AMOUNT_MESSAGE) String amount,
                                    @NotNull TransactionDirection direction,
                                    @Size(max = 500) String description,
                                    @Size(max = 100) String reference,
                                    @Size(max = 64) String category) {
    }

    /** {@code source} is CSV (the default), PDF or EMAIL: whatever the preview reported. */
    public record StatementConfirmRequest(@NotNull UUID accountId,
                                          @NotEmpty @Size(max = ImportLimits.MAX_CONFIRM_ROWS)
                                          List<@Valid @NotNull ConfirmRowRequest> rows,
                                          TransactionSource source) {
    }

    /** {@code source} is MANUAL or CHAT. */
    public record EntriesConfirmRequest(@NotNull UUID accountId,
                                        @NotNull TransactionSource source,
                                        @NotEmpty @Size(max = ImportLimits.MAX_CONFIRM_ROWS)
                                        List<@Valid @NotNull ConfirmRowRequest> rows) {
    }

    public record CreateRuleRequest(RuleMatchType matchType,
                                    @NotBlank @Size(max = 200) String pattern,
                                    @NotBlank @Size(max = 64) String category,
                                    @Min(0) @Max(1000) Integer priority) {
    }

    /** {@code createRule} defaults to true: the correction teaches a rule for the merchant. */
    public record CategoryCorrectionRequest(@NotNull @PositiveOrZero Long version,
                                            @NotBlank @Size(max = 64) String category,
                                            Boolean createRule) {
    }

    // ------------------------------------------------------------------ responses

    public record FormatResponse(String id, String name) {
        static FormatResponse from(StatementParser parser) {
            return new FormatResponse(parser.formatId(), parser.displayName());
        }
    }

    public record PreviewRowResponse(int lineNumber, LocalDate date, String amount, String currency,
                                     TransactionDirection direction, String description, String reference,
                                     DuplicateStatus duplicate, String suggestedCategory,
                                     CategorySuggestion.Source categorySource, Set<InjectionFlag> flags) {
        static PreviewRowResponse from(PreviewRow row) {
            NormalizedTransaction t = row.transaction();
            CategorySuggestion category = row.suggestedCategory();
            return new PreviewRowResponse(row.lineNumber(), t.date(), t.amount().toPlainString(),
                    t.amount().currency().getCurrencyCode(), t.direction(), t.description(), t.reference(),
                    row.duplicate(), category == null ? null : category.category(),
                    category == null ? null : category.source(), row.flags());
        }
    }

    public record RowErrorResponse(int lineNumber, String message) {
        static RowErrorResponse from(RowError error) {
            return new RowErrorResponse(error.lineNumber(), error.message());
        }
    }

    public record PreviewSummary(int rows, int errors, long duplicates, long possibleDuplicates, long flagged) {
    }

    public record PreviewResponse(String formatId, UUID accountId, TransactionSource source,
                                  List<PreviewRowResponse> rows, List<RowErrorResponse> errors,
                                  PreviewSummary summary) {
        static PreviewResponse from(Preview preview) {
            List<PreviewRow> rows = preview.rows();
            PreviewSummary summary = new PreviewSummary(rows.size(), preview.errors().size(),
                    rows.stream().filter(r -> r.duplicate() == DuplicateStatus.DUPLICATE
                            || r.duplicate() == DuplicateStatus.DUPLICATE_IN_BATCH).count(),
                    rows.stream().filter(r -> r.duplicate() == DuplicateStatus.POSSIBLE_DUPLICATE).count(),
                    rows.stream().filter(r -> !r.flags().isEmpty()).count());
            return new PreviewResponse(preview.formatId(), preview.accountId(), preview.source(),
                    rows.stream().map(PreviewRowResponse::from).toList(),
                    preview.errors().stream().map(RowErrorResponse::from).toList(), summary);
        }
    }

    public record ConfirmedRowResponse(int index, ConfirmStatus status, UUID transactionId) {
        static ConfirmedRowResponse from(ConfirmedRow row) {
            return new ConfirmedRowResponse(row.index(), row.status(), row.transactionId());
        }
    }

    public record ConfirmResponse(UUID accountId, TransactionSource source, long created, long alreadyConfirmed,
                                  long skippedDuplicates, List<ConfirmedRowResponse> rows) {
        static ConfirmResponse from(ConfirmResult result) {
            return new ConfirmResponse(result.accountId(), result.source(), result.count(ConfirmStatus.CREATED),
                    result.count(ConfirmStatus.ALREADY_CONFIRMED), result.count(ConfirmStatus.SKIPPED_DUPLICATE),
                    result.rows().stream().map(ConfirmedRowResponse::from).toList());
        }

        /** True when nothing new was written, i.e. a full replay. */
        boolean isReplay() {
            return created == 0 && alreadyConfirmed > 0;
        }
    }

    public record RuleResponse(UUID id, RuleMatchType matchType, String pattern, String category, int priority,
                               RuleOrigin origin, Instant createdAt, long version) {
        static RuleResponse from(RuleView rule) {
            return new RuleResponse(rule.id(), rule.matchType(), rule.pattern(), rule.category(), rule.priority(),
                    rule.origin(), rule.createdAt(), rule.version());
        }
    }

    public record CorrectionResponse(UUID transactionId, String category, long version, RuleResponse rule) {
        static CorrectionResponse from(Correction correction) {
            return new CorrectionResponse(correction.transaction().id(), correction.transaction().category(),
                    correction.transaction().version(), correction.rule() == null ? null : RuleResponse.from(correction.rule()));
        }
    }

    // ------------------------------------------------------------------ conversion

    static Money money(String amount, Currency currency) {
        Money money = Money.of(amount, currency);
        if (!money.isPositive() || money.toBigDecimal().compareTo(LedgerLimits.MAX_REQUEST_AMOUNT) >= 0) {
            throw new InvalidRequestException("Amounts must be positive and below 10^"
                    + LedgerLimits.MAX_REQUEST_AMOUNT_INTEGER_DIGITS + ".");
        }
        return money;
    }

    static ManualRow manualRow(ManualRowRequest row, Currency currency) {
        return new ManualRow(row.date(), money(row.amount(), currency), row.direction(), row.description(),
                row.reference());
    }

    static ConfirmRow confirmRow(ConfirmRowRequest row, Currency currency) {
        return new ConfirmRow(row.date(), money(row.amount(), currency), row.direction(), row.description(),
                row.reference(), row.category());
    }
}
