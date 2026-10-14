package com.centsible.app.ledger;

import com.centsible.app.web.InvalidRequestException;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerLimits;
import com.centsible.core.ledger.SplitLine;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import com.centsible.core.money.SupportedCurrencies;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Request and response records for the account and transaction endpoints. Amounts travel as decimal
 * strings (e.g. {@code "1250.50"}), never as JSON numbers, so no client or parser turns them into floats.
 */
public final class LedgerDtos {

    /**
     * Up to {@link LedgerLimits#MAX_REQUEST_AMOUNT_INTEGER_DIGITS} (12) integer digits and 4 decimals, so every
     * amount accepted over the API is below 10^12, well inside NUMERIC(19,4). See {@link LedgerLimits}.
     */
    public static final String AMOUNT_PATTERN =
            "^\\d{1," + LedgerLimits.MAX_REQUEST_AMOUNT_INTEGER_DIGITS + "}(\\.\\d{1,4})?$";
    public static final String SIGNED_AMOUNT_PATTERN =
            "^-?\\d{1," + LedgerLimits.MAX_REQUEST_AMOUNT_INTEGER_DIGITS + "}(\\.\\d{1,4})?$";
    public static final String CURRENCY_PATTERN = "^[A-Z]{3}$";
    private static final String AMOUNT_MESSAGE = "must be a decimal string below 10^"
            + LedgerLimits.MAX_REQUEST_AMOUNT_INTEGER_DIGITS + " with at most 4 decimal places";

    private LedgerDtos() {
    }

    // ------------------------------------------------------------------ accounts

    /**
     * @param currency       ISO 4217 code; INR when omitted
     * @param openingBalance optional; may be negative (e.g. card dues)
     * @param openingDate    date of the opening balance; today (India) when omitted
     */
    public record CreateAccountRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull AccountType type,
            @Pattern(regexp = CURRENCY_PATTERN) String currency,
            @Pattern(regexp = SIGNED_AMOUNT_PATTERN, message = AMOUNT_MESSAGE) String openingBalance,
            LocalDate openingDate) {
    }

    /**
     * @param balance          decimal string, or null when {@code balanceAvailable} is false
     * @param balanceAvailable false only if the derived balance is outside the representable range
     */
    public record AccountResponse(UUID id, String name, AccountType type, String currency, String balance,
                                  boolean balanceAvailable, Instant createdAt, long version) {
        static AccountResponse from(AccountView view) {
            return new AccountResponse(view.id(), view.name(), view.type(), view.currency().getCurrencyCode(),
                    view.balanceAvailable() ? view.balance().toPlainString() : null, view.balanceAvailable(),
                    view.createdAt(), view.version());
        }
    }

    // ------------------------------------------------------------------ transactions

    /**
     * @param toAccountId required for TRANSFER (one of the user's accounts), absent otherwise
     * @param amount      positive decimal string in the account's currency
     * @param currency    ISO 4217 code; INR when omitted; must match the account
     */
    public record RecordTransactionRequest(
            @NotNull TransactionKind kind,
            @NotNull UUID accountId,
            UUID toAccountId,
            @NotBlank @Pattern(regexp = AMOUNT_PATTERN, message = AMOUNT_MESSAGE) String amount,
            @Pattern(regexp = CURRENCY_PATTERN) String currency,
            @NotNull LocalDate date,
            @Size(max = 500) String description,
            @Size(max = 64) String category,
            @Size(max = 20) List<@NotBlank @Size(max = 50) String> tags,
            @Size(max = 50) List<@Valid @NotNull SplitRequest> splits) {
    }

    public record SplitRequest(
            @NotBlank @Pattern(regexp = AMOUNT_PATTERN, message = AMOUNT_MESSAGE) String amount,
            @Size(max = 64) String category,
            @Size(max = 200) String note) {
    }

    /**
     * Full replacement of the editable details. {@code version} must match the current version.
     * {@code currency} (INR when omitted) is the currency of the split amounts and must match the transaction.
     */
    public record UpdateTransactionDetailsRequest(
            @NotNull @PositiveOrZero Long version,
            @Pattern(regexp = CURRENCY_PATTERN) String currency,
            @Size(max = 500) String description,
            @Size(max = 64) String category,
            @Size(max = 20) List<@NotBlank @Size(max = 50) String> tags,
            @Size(max = 50) List<@Valid @NotNull SplitRequest> splits) {
    }

    /** Both optional. {@code date} defaults to the original transaction's date. */
    public record ReverseTransactionRequest(LocalDate date, @Size(max = 500) String reason) {
    }

    public record SplitResponse(String amount, String category, String note) {
        static SplitResponse from(SplitLine split) {
            return new SplitResponse(split.amount().toPlainString(), split.category(), split.note());
        }
    }

    /** @param source where the transaction came from (MANUAL, CSV, CHAT, ...); null for opening balances and reversals */
    public record TransactionResponse(UUID id, TransactionKind kind, UUID accountId, UUID toAccountId,
                                      String amount, String currency, LocalDate date, String description,
                                      String category, List<String> tags, List<SplitResponse> splits,
                                      UUID reversesTransactionId, UUID reversedByTransactionId,
                                      Instant createdAt, Instant updatedAt, long version,
                                      TransactionSource source) {
        static TransactionResponse from(TransactionView view) {
            return new TransactionResponse(view.id(), view.kind(), view.accountId(), view.toAccountId(),
                    view.amount().toPlainString(), view.amount().currency().getCurrencyCode(), view.date(),
                    view.description(), view.category(), view.tags(),
                    view.splits().stream().map(SplitResponse::from).toList(), view.reversesTransactionId(),
                    view.reversedByTransactionId(), view.createdAt(), view.updatedAt(), view.version(),
                    view.source());
        }
    }

    /** A stable page shape (Spring's {@code Page} JSON is not a stable contract). */
    public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {
        static <S, T> PageResponse<T> from(Page<S> page, Function<S, T> mapper) {
            return new PageResponse<>(page.getContent().stream().map(mapper).toList(), page.getNumber(),
                    page.getSize(), page.getTotalElements(), page.getTotalPages());
        }
    }

    // ------------------------------------------------------------------ conversion helpers

    /** INR when omitted; otherwise a known ISO 4217 code that is also in {@link SupportedCurrencies#ALL}. */
    public static Currency currency(String code) {
        if (code == null) {
            return Money.INR;
        }
        Currency currency;
        try {
            currency = Currency.getInstance(code);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("Unknown currency: " + code);
        }
        if (!SupportedCurrencies.isSupported(currency)) {
            throw new InvalidRequestException("Unsupported currency: " + code + ". Supported: "
                    + SupportedCurrencies.codes() + ".");
        }
        return currency;
    }

    /**
     * Null in, null out. The pattern was already validated, so parsing is exact; the 10^12 cap is re-checked
     * here so a caller that skipped bean validation still cannot pass a larger amount.
     */
    public static Money money(String amount, Currency currency) {
        if (amount == null) {
            return null;
        }
        Money money = Money.of(amount, currency);
        if (money.toBigDecimal().abs().compareTo(LedgerLimits.MAX_REQUEST_AMOUNT) >= 0) {
            throw new InvalidRequestException(
                    "Amounts must be below 10^" + LedgerLimits.MAX_REQUEST_AMOUNT_INTEGER_DIGITS + ".");
        }
        return money;
    }

    static List<SplitLine> splits(List<SplitRequest> splits, Currency currency) {
        if (splits == null) {
            return List.of();
        }
        return splits.stream()
                .map(split -> new SplitLine(money(split.amount(), currency), split.category(), split.note()))
                .toList();
    }
}
